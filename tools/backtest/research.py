"""短线突破策略回测研究（2026 年 11 月 A 股日线）。

只做研究：信号只用当日及之前的 K 线，次日开盘入场，出场按止盈/止损/时间止损逐日推进。
输出 Markdown 表格，供 DS/STR 文档引用。

用法：
    python tools/backtest/research.py --csv tests/backtest/data/klines_2026.csv
"""

from __future__ import annotations

import argparse
import csv
import itertools
import os
import statistics
from collections import defaultdict
from dataclasses import dataclass, replace

NOV_START = "2026-11-02"
NOV_END = "2026-11-30"
WARMUP = 60          # 需要 60 根算 60 日位置，回测窗口前留足
COST = 0.0025        # 双边成本：佣金 0.06% + 印花税 0.05%(卖) + 滑点，合并 0.25%
LIMIT_MAIN = 0.10
LIMIT_GEM = 0.20


@dataclass
class Bar:
    date: str
    open: float
    high: float
    low: float
    close: float
    volume: float


@dataclass
class Config:
    lookback: int = 20        # 突破 N 日新高
    buffer: float = 0.005     # 突破幅度
    vol_mult: float = 1.5     # 量能 / 20 日均量
    chg_min: float = 2.0      # 当日涨幅下限(%)
    chg_max: float = 7.0      # 当日涨幅上限(%)，避免追涨停
    take: float = 5.5         # 止盈(%)
    stop: float = 3.0         # 止损(%)
    hold: int = 3             # 最长持有交易日
    exit_ma: int = 5          # 收盘跌破 N 日线离场，0=不启用
    max_gap: float = 0.05     # 次日开盘高开超过该幅度则放弃（追不进）
    require_bull: bool = True  # 收盘 > MA5 > MA20
    market_ma: int = 0        # >0 时要求市场等权指数在 N 日线上方
    close_pos: float = 0.0    # 收盘位于当日振幅的该分位以上（0=不启用）


def load(path: str) -> dict[str, list[Bar]]:
    series: dict[str, list[Bar]] = defaultdict(list)
    with open(path, encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            try:
                series[row["symbol"]].append(Bar(
                    date=row["date"], open=float(row["open"]), high=float(row["high"]),
                    low=float(row["low"]), close=float(row["close"]), volume=float(row["volume"]),
                ))
            except (ValueError, KeyError):
                continue
    for bars in series.values():
        bars.sort(key=lambda b: b.date)
    return {k: v for k, v in series.items() if len(v) > WARMUP + 10}


def ma(bars: list[Bar], i: int, n: int) -> float | None:
    if i + 1 < n:
        return None
    return sum(b.close for b in bars[i - n + 1: i + 1]) / n


def prior_high(bars: list[Bar], i: int, n: int) -> float | None:
    if i < n:
        return None
    return max(b.high for b in bars[i - n: i])


def avg_vol(bars: list[Bar], i: int, n: int) -> float:
    if i < n:
        return 0.0
    return sum(b.volume for b in bars[i - n: i]) / n


def limit_pct(symbol: str) -> float:
    code = symbol.split(".")[0]
    return LIMIT_GEM if code.startswith(("300", "301", "688")) else LIMIT_MAIN


def market_index(series: dict[str, list[Bar]]) -> dict[str, float]:
    """等权指数：当天所有样本股的涨跌幅均值累乘，作为市场温度的代理。"""
    by_date: dict[str, list[float]] = defaultdict(list)
    for bars in series.values():
        for i in range(1, len(bars)):
            by_date[bars[i].date].append(bars[i].close / bars[i - 1].close - 1.0)
    level = 1.0
    out: dict[str, float] = {}
    for date in sorted(by_date):
        level *= 1.0 + statistics.mean(by_date[date])
        out[date] = level
    return out


def load_index(path: str) -> dict[str, float]:
    """沪深300 收盘价序列：date -> close（新浪日线，CSV 无表头）。"""
    out: dict[str, float] = {}
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            parts = line.strip().split(",")
            if len(parts) < 3:
                continue
            try:
                out[parts[0]] = float(parts[2])
            except ValueError:
                continue
    return out


def market_ok(index: dict[str, float], date: str, n: int) -> bool:
    dates = [d for d in index if d <= date]
    if n <= 0 or len(dates) < n:
        return True
    window = dates[-n:]
    if date not in index:
        return True
    return index[date] >= statistics.mean(index[d] for d in window)


def signal(bars: list[Bar], i: int, cfg: Config, index: dict[str, float] | None = None) -> bool:
    if i < max(WARMUP, cfg.lookback + 1):
        return False
    if cfg.market_ma > 0 and index is not None and not market_ok(index, bars[i].date, cfg.market_ma):
        return False
    prev_high = prior_high(bars, i, cfg.lookback)
    v_avg = avg_vol(bars, i, 20)
    if prev_high is None or v_avg <= 0:
        return False
    bar = bars[i]
    prev = bars[i - 1]
    chg = (bar.close / prev.close - 1.0) * 100.0
    if not (cfg.chg_min <= chg <= cfg.chg_max):
        return False
    if bar.close <= prev_high * (1.0 + cfg.buffer):
        return False
    if bar.volume < v_avg * cfg.vol_mult:
        return False
    if cfg.close_pos > 0:
        rng = bar.high - bar.low
        if rng <= 0 or (bar.close - bar.low) / rng < cfg.close_pos:
            return False
    if cfg.require_bull:
        m5, m20 = ma(bars, i, 5), ma(bars, i, 20)
        if not m5 or not m20 or not (bar.close > m5 > m20):
            return False
    return True


def simulate(bars: list[Bar], entry_idx: int, cfg: Config, symbol: str) -> dict | None:
    """entry_idx 为信号日；次日开盘入场。"""
    entry_bar = bars[entry_idx + 1]
    cost = entry_bar.open
    if cost <= 0:
        return None
    sig_close = bars[entry_idx].close
    if cost >= sig_close * (1.0 + cfg.max_gap):
        return None  # 高开太多，不追
    lim = limit_pct(symbol)
    if cost >= sig_close * (1.0 + lim * 0.95):
        return None  # 一字/接近涨停，买不进
    take_price = cost * (1.0 + cfg.take / 100.0)
    stop_price = cost * (1.0 - cfg.stop / 100.0)

    for offset in range(0, cfg.hold + 1):
        idx = entry_idx + 1 + offset
        if idx >= len(bars):
            break
        bar = bars[idx]
        if bar.low <= stop_price:
            return trade(cost, stop_price, idx - entry_idx - 1, "止损", symbol)
        if bar.high >= take_price:
            return trade(cost, take_price, idx - entry_idx - 1, "止盈", symbol)
        if cfg.exit_ma > 0:
            m = ma(bars, idx, cfg.exit_ma)
            if m and bar.close < m and offset > 0:
                return trade(cost, bar.close, idx - entry_idx - 1, "破线", symbol)
        if offset == cfg.hold:
            return trade(cost, bar.close, idx - entry_idx - 1, "到期", symbol)
    last = bars[min(entry_idx + 1 + cfg.hold, len(bars) - 1)]
    return trade(cost, last.close, cfg.hold, "截断", symbol)


def trade(cost: float, exit_price: float, days: int, reason: str, symbol: str) -> dict:
    gross = exit_price / cost - 1.0
    net = gross - COST
    return {"symbol": symbol, "ret": net, "days": days, "reason": reason}


def run(series: dict[str, list[Bar]], cfg: Config, start: str = NOV_START, end: str = NOV_END,
        index: dict[str, float] | None = None, top_k: int = 0) -> list[dict]:
    """top_k>0 时按「量能倍数 × 突破幅度」每日只取前 K 个信号，模拟有限资金。"""
    signals: list[tuple[str, int, float]] = []
    for symbol, bars in series.items():
        for i, bar in enumerate(bars):
            if not (start <= bar.date <= end) or i + 2 >= len(bars):
                continue
            if not signal(bars, i, cfg, index):
                continue
            quality = bar.volume / max(avg_vol(bars, i, 20), 1.0)
            signals.append((symbol, i, quality))
    if top_k > 0:
        by_date: dict[str, list[tuple[str, int, float]]] = defaultdict(list)
        for symbol, i, q in signals:
            by_date[series[symbol][i].date].append((symbol, i, q))
        picked: list[tuple[str, int, float]] = []
        for date, items in by_date.items():
            picked.extend(sorted(items, key=lambda x: -x[2])[:top_k])
        signals = picked

    trades = []
    for symbol, i, _ in signals:
        bars = series[symbol]
        t = simulate(bars, i, cfg, symbol)
        if t:
            t["date"] = bars[i].date
            trades.append(t)
    return trades


def stats(trades: list[dict]) -> dict:
    if not trades:
        return {"n": 0}
    rets = [t["ret"] for t in trades]
    wins = [r for r in rets if r > 0]
    return {
        "n": len(rets),
        "hit5": sum(1 for r in rets if r >= 0.05) / len(rets),
        "win": len(wins) / len(rets),
        "avg": statistics.mean(rets),
        "med": statistics.median(rets),
        "best": max(rets),
        "worst": min(rets),
        "avg_days": statistics.mean(t["days"] for t in trades),
    }


def fmt(name: str, s: dict) -> str:
    if s["n"] == 0:
        return f"| {name} | 0 | - | - | - | - |"
    return (f"| {name} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | "
            f"{s['avg']*100:+.2f}% | {s['avg_days']:.1f} |")


def baseline(series: dict[str, list[Bar]], cfg: Config) -> dict:
    """基准：11 月每个交易日全样本随机等权买入，同样出场规则，衡量「策略到底有没有超额」。"""
    trades = []
    for symbol, bars in series.items():
        for i, bar in enumerate(bars):
            if not (NOV_START <= bar.date <= NOV_END) or i + 2 >= len(bars):
                continue
            t = simulate(bars, i, cfg, symbol)
            if t:
                t["date"] = bar.date
                trades.append(t)
    return stats(trades)


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=os.path.join(root, "tests/backtest/data/klines_2026.csv"))
    parser.add_argument("--grid", action="store_true")
    args = parser.parse_args()

    series = load(args.csv)
    print(f"样本：{len(series)} 只，{sum(len(v) for v in series.values())} 根日线\n")

    base_cfg = Config()
    print("## 基准（11 月逐日全样本买入，同出场规则）\n")
    print("| 口径 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |")
    print("| --- | --- | --- | --- | --- | --- |")
    print(fmt("随机买入（TP5.5/SL3/3日）", baseline(series, base_cfg)))

    print("\n## 初始参数\n")
    print("| 口径 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |")
    print("| --- | --- | --- | --- | --- | --- |")
    print(fmt("突破20日新高+放量1.5", stats(run(series, base_cfg))))

    if not args.grid:
        return 0

    grid = []
    for lookback, vol_mult, chg_min, chg_max in itertools.product(
            (10, 20, 30, 60), (1.2, 1.5, 2.0, 2.5), (1.0, 2.0, 3.0), (5.0, 7.0, 9.5)):
        for take, stop, hold in ((5.5, 3.0, 3), (6.0, 3.0, 5), (5.5, 2.5, 5), (8.0, 4.0, 10)):
            cfg = Config(lookback=lookback, vol_mult=vol_mult, chg_min=chg_min, chg_max=chg_max,
                         take=take, stop=stop, hold=hold)
            trades = run(series, cfg)
            s = stats(trades)
            if s["n"] >= 30:
                grid.append((s, cfg))
    grid.sort(key=lambda x: x[0]["hit5"], reverse=True)
    print("\n## 按「≥5% 占比」排序前 15 组（笔数 ≥ 30）\n")
    print("| 参数 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    for s, cfg in grid[:15]:
        tag = (f"L{cfg.lookback}/V{cfg.vol_mult}/C{cfg.chg_min}-{cfg.chg_max}/"
               f"TP{cfg.take}/SL{cfg.stop}/H{cfg.hold}")
        print(f"| {tag} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")

    grid.sort(key=lambda x: x[0]["avg"], reverse=True)
    print("\n## 按「平均收益」排序前 10 组\n")
    print("| 参数 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    for s, cfg in grid[:10]:
        tag = (f"L{cfg.lookback}/V{cfg.vol_mult}/C{cfg.chg_min}-{cfg.chg_max}/"
               f"TP{cfg.take}/SL{cfg.stop}/H{cfg.hold}")
        print(f"| {tag} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())