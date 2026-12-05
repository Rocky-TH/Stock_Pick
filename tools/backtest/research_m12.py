"""M12 扩窗研究：6~12 月真实日线，逐层加过滤，看「≥5% 收益占比」能推到多少。

与 Kotlin 回测引擎逐条对齐（选股阈值、次日开盘入场、止损先于止盈、破线、成本 0.25%），
先用出厂参数复现 M10 的 11 月口径做一致性校验，再做扩窗与新增维度的搜索。

用法：
    python tools/backtest/research_m12.py
输出：
    tests/backtest/out/m12_research.md
"""

from __future__ import annotations

import csv
import math
import statistics
from collections import defaultdict
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "tests" / "backtest" / "data" / "klines_2026.csv"
INDEX = ROOT / "tests" / "backtest" / "data" / "index_000300.csv"
OUT = ROOT / "tests" / "backtest" / "out" / "m12_research.md"

COST = 0.0025
MIN_BARS = 62
PERCENT = 100.0


class Bar:
    __slots__ = ("d", "o", "h", "l", "c", "v", "amt")

    def __init__(self, d: date, o: float, h: float, l: float, c: float, v: float, amt: float):
        self.d, self.o, self.h, self.l, self.c, self.v, self.amt = d, o, h, l, c, v, amt


def load() -> dict[str, list[Bar]]:
    series: dict[str, list[Bar]] = defaultdict(list)
    with DATA.open(encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            try:
                series[row["symbol"]].append(
                    Bar(
                        date.fromisoformat(row["date"]),
                        float(row["open"]),
                        float(row["high"]),
                        float(row["low"]),
                        float(row["close"]),
                        float(row["volume"]),
                        float(row["amount"] or 0),
                    )
                )
            except (ValueError, KeyError):
                continue
    for bars in series.values():
        bars.sort(key=lambda b: b.d)
    return dict(series)


def load_index() -> dict[date, float]:
    out: dict[date, float] = {}
    with INDEX.open(encoding="utf-8") as fh:
        for row in csv.reader(fh):
            if len(row) < 5:
                continue
            out[date.fromisoformat(row[0])] = float(row[4])
    return out


def ma(bars: list[Bar], period: int, end: int | None = None) -> float | None:
    end = len(bars) if end is None else end
    if period <= 0 or end < period:
        return None
    return sum(b.c for b in bars[end - period:end]) / period


def avg_volume(bars: list[Bar], period: int, end: int) -> float:
    if end < period:
        return 0.0
    return sum(b.v for b in bars[end - period:end]) / period


def limit_of(symbol: str) -> float:
    code = symbol.split(".")[0]
    return 0.20 if code[:3] in ("300", "301", "688") else 0.10


def index_ok(idx: dict[date, float], dates: list[date], day: date, period: int) -> bool:
    if period <= 0:
        return True
    closes = [idx[d] for d in dates if d <= day and d in idx]
    if len(closes) < period:
        return False
    return closes[-1] > sum(closes[-period:]) / period


def index_dates() -> list[date]:
    return sorted(load_index())


class Pick:
    def __init__(self, lookback=10, vol=2.0, chg_min=2.0, chg_max=9.5, pos=0.85,
                 vol_cap=99.0, trend_min=-99.0, above_ma60=False, idx_ma=0):
        self.lookback, self.vol, self.chg_min, self.chg_max, self.pos = lookback, vol, chg_min, chg_max, pos
        self.vol_cap, self.trend_min, self.above_ma60, self.idx_ma = vol_cap, trend_min, above_ma60, idx_ma


class Sell:
    def __init__(self, take=5.5, stop=8.0, hold=3, break_ma=5):
        self.take, self.stop, self.hold, self.break_ma = take, stop, hold, break_ma


def scan(series: dict[str, list[Bar]], pick: Pick, start: date, end: date,
         idx: dict[date, float], idates: list[date]) -> list[tuple[str, int]]:
    out = []
    for code, bars in series.items():
        for i in range(MIN_BARS, len(bars) - 1):
            day = bars[i].d
            if day < start or day > end:
                continue
            close = bars[i].c
            prev = bars[i - 1].c
            if prev <= 0:
                continue
            chg = (close / prev - 1) * PERCENT
            if pick.chg_min is not None and chg < pick.chg_min:
                continue
            if pick.chg_max is not None and chg > pick.chg_max:
                continue
            hi = bars[i - pick.lookback - 1:i]
            if len(hi) < pick.lookback:
                continue
            prior_high = max(b.h for b in hi) if hi else 0.0
            if prior_high <= 0 or close <= prior_high * 1.005:
                continue
            ma5, ma20 = ma(bars, 5, i + 1), ma(bars, 20, i + 1)
            if not ma5 or not ma20 or ma5 <= ma20:
                continue
            if pick.pos > 0:
                rng = bars[i].h - bars[i].l
                pos = 0.5 if rng <= 0 else (close - bars[i].l) / rng
                if pos < pick.pos:
                    continue
            a20 = avg_volume(bars, 20, i + 1)
            if pick.vol > 0 and (a20 <= 0 or bars[i].v < a20 * pick.vol):
                continue
            if pick.vol_cap < 99 and a20 > 0 and bars[i].v > a20 * pick.vol_cap:
                continue
            if pick.trend_min > -99 and (close / ma20 - 1) * PERCENT < pick.trend_min:
                continue
            if pick.above_ma60:
                ma60 = ma(bars, 60, i + 1)
                if not ma60 or close <= ma60:
                    continue
            if not index_ok(idx, idates, day, pick.idx_ma):
                continue
            out.append((code, i))
    return out


def simulate(bars: list[Bar], i: int, sell: Sell, max_gap: float, symbol: str) -> tuple[float, int, str] | None:
    sig_close = bars[i].c
    entry = bars[i + 1].o
    if entry <= 0:
        return None
    if entry >= sig_close * (1 + max_gap / PERCENT):
        return None
    if entry >= sig_close * (1 + limit_of(symbol) * 0.95):
        return None
    take_p = entry * (1 + sell.take / PERCENT)
    stop_p = entry * (1 - sell.stop / PERCENT)
    hold = max(sell.hold, 1)
    for offset in range(hold + 1):
        j = i + 1 + offset
        if j >= len(bars):
            break
        b = bars[j]
        if b.l <= stop_p:
            return (stop_p / entry - 1 - COST, offset, "止损")
        if b.h >= take_p:
            return (take_p / entry - 1 - COST, offset, "止盈")
        if sell.break_ma > 0 and offset > 0:
            m = ma(bars, sell.break_ma, j + 1)
            if m and b.c < m:
                return (b.c / entry - 1 - COST, offset, "破线")
        if offset == hold:
            return (b.c / entry - 1 - COST, offset, "到期")
    last = len(bars) - 1
    return (bars[last].c / entry - 1 - COST, hold, "截断")


def run(series, picks, sell, max_gap, max_per_day=0):
    trades = []
    for code, i in picks:
        best = simulate(series[code], i, sell, max_gap, code)
        if best is None:
            continue
        trades.append((code, series[code][i].d, *best))
    return trades


def stats(trades):
    if not trades:
        return dict(n=0, hit5=0.0, win=0.0, avg=0.0, days=0.0)
    rets = [t[2] for t in trades]
    return dict(
        n=len(rets),
        hit5=sum(1 for r in rets if r >= 0.05) / len(rets),
        win=sum(1 for r in rets if r > 0) / len(rets),
        avg=sum(rets) / len(rets),
        days=sum(t[3] for t in trades) / len(trades),
    )


def fmt(md: list[str], label: str, s, extra=""):
    md.append(
        f"| {label} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% | "
        f"{s['days']:.1f} {extra}|"
    )


HEADER = "| 方案 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |\n| --- | --- | --- | --- | --- | --- |"


def main() -> None:
    series = load()
    idx = load_index()
    idates = sorted(idx)
    start, end = date(2026, 6, 1), date(2026, 12, 4)
    nov_start, nov_end = date(2026, 11, 2), date(2026, 11, 30)
    md: list[str] = []
    md.append("# M12 扩窗研究（2026-06-01 ~ 2026-12-04，1012 只）\n")
    md.append(f"样本 {len(series)} 只；成本双边 0.25%。\n")

    # 0. 与 Kotlin 的 11 月口径对齐（出厂参数）
    base_pick = Pick()
    base_sell = Sell(take=5.5, stop=8.0, hold=3, break_ma=5)
    sig_nov = scan(series, base_pick, nov_start, nov_end, idx, idates)
    s_nov = stats(run(series, sig_nov, base_sell, 5.0))
    md.append("## 0. 口径校验（11 月、出厂参数）\n")
    md.append(HEADER)
    fmt(md, "Kotlin 应输出 34 笔 / 47.1% / 61.8% / +0.70%", s_nov)
    md.append("")

    # 1. 出厂参数在 6 个月上的表现 + 分月
    sig_all = scan(series, base_pick, start, end, idx, idates)
    trades = run(series, sig_all, base_sell, 5.0)
    md.append("## 1. 出厂参数扩窗：整体与分月\n")
    md.append(HEADER)
    fmt(md, "6 个月整体", stats(trades))
    months = defaultdict(list)
    for t in trades:
        months[t[1].strftime("%Y-%m")].append(t)
    for m in sorted(months):
        fmt(md, m, stats(months[m]))
    md.append("")

    # 2. 出场参数：破线是不是主要亏钱来源
    md.append("## 2. 出场参数（选股不变：10 日新高 / 量能 2 倍 / 涨幅 2~9.5 / 分位 0.85）\n")
    md.append(HEADER)
    for take in (5.5, 6.5, 8.0):
        for stop in (3.0, 5.0, 8.0):
            for hold in (3, 5, 10, 20):
                for bm in (0, 5, 10):
                    s = stats(run(series, sig_all, Sell(take, stop, hold, bm), 5.0))
                    fmt(md, f"止盈{take}/止损{stop}/持有{hold}/破线{bm or '不限'}", s)
    md.append("")

    # 3. 入场维度：市场闸门 / 追高上限 / 量能上限 / 趋势下限
    md.append("## 3. 入场维度（出场固定 止盈5.5/止损3/持有10/不破线）\n")
    md.append(HEADER)
    fixed_sell = Sell(5.5, 3.0, 10, 0)
    for idx_ma in (0, 5, 10, 20):
        for gap in (0.0, 0.5, 1.0, 2.0, 5.0):
            pick = Pick(idx_ma=idx_ma)
            picks = scan(series, pick, start, end, idx, idates)
            s = stats(run(series, picks, fixed_sell, gap))
            fmt(md, f"指数MA{idx_ma or '关'}/追高≤{gap}%", s)
    md.append("")
    for vol_cap in (2.5, 3.0, 4.0, 99):
        for trend_min in (-99, 0.0, 3.0, 5.0, 8.0):
            pick = Pick(vol_cap=vol_cap, trend_min=trend_min, idx_ma=20)
            picks = scan(series, pick, start, end, idx, idates)
            s = stats(run(series, picks, fixed_sell, 1.0))
            fmt(md, f"量能≤{vol_cap}倍/距MA20≥{trend_min if trend_min > -99 else '不限'}%", s)
    md.append("")

    # 4. 组合最优 + 11 月/样本外一致性
    md.append("## 4. 候选方案：扩窗 vs 11 月 vs 10 月（同参数）\n")
    md.append(HEADER)
    candidates = {
        "A 出厂": (Pick(), Sell(5.5, 8.0, 3, 5), 5.0),
        "B 去破线+持有10": (Pick(), Sell(5.5, 3.0, 10, 0), 1.0),
        "C 指数闸门MA20": (Pick(idx_ma=20), Sell(5.5, 3.0, 10, 0), 1.0),
        "D C+量能≤3倍": (Pick(idx_ma=20, vol_cap=3.0), Sell(5.5, 3.0, 10, 0), 1.0),
        "E D+距MA20≥3%": (Pick(idx_ma=20, vol_cap=3.0, trend_min=3.0), Sell(5.5, 3.0, 10, 0), 1.0),
        "F E+止盈6.5持有20": (Pick(idx_ma=20, vol_cap=3.0, trend_min=3.0), Sell(6.5, 3.0, 20, 0), 1.0),
        "G E+突破20日": (Pick(lookback=20, idx_ma=20, vol_cap=3.0, trend_min=3.0),
                          Sell(5.5, 3.0, 10, 0), 1.0),
    }
    windows = [("6~12月", start, end), ("11月", nov_start, nov_end), ("10月", date(2026, 10, 1), date(2026, 10, 31))]
    for name, (pick, sell, gap) in candidates.items():
        for wname, ws, we in windows:
            picks = scan(series, pick, ws, we, idx, idates)
            s = stats(run(series, picks, sell, gap))
            fmt(md, f"{name}（{wname}）", s)
    md.append("")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(md), encoding="utf-8")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()