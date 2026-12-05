"""M13 归因与寻优：把「赚的」和「亏的」拆开看，再针对 1~4 日短线重标策略。

与 Kotlin `BacktestEngine` 同口径：次日开盘入场、追高闸门取买入规则（默认 0%）、
**收盘价止损**（`stopOnClose=true`）、止盈按盘中最高价成交、双边成本 0.25%。

用法：
    python tools/backtest/features_m13.py            # 控制台速看
    python tools/backtest/features_m13.py --md       # 写 tests/backtest/out/m13_features.md
"""

from __future__ import annotations

import argparse
import csv
import statistics
from collections import defaultdict
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "tests" / "backtest" / "data" / "klines_long.csv"
OUT = ROOT / "tests" / "backtest" / "out" / "m13_features.md"

COST = 0.0025
MIN_BARS = 62
PERCENT = 100.0


class Bar:
    __slots__ = ("d", "o", "h", "l", "c", "v", "amt")

    def __init__(self, d, o, h, l, c, v, amt):
        self.d, self.o, self.h, self.l, self.c, self.v, self.amt = d, o, h, l, c, v, amt


def load() -> dict[str, list[Bar]]:
    series: dict[str, list[Bar]] = defaultdict(list)
    with DATA.open(encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            try:
                series[row["symbol"]].append(
                    Bar(
                        date.fromisoformat(row["date"]),
                        float(row["open"]), float(row["high"]),
                        float(row["low"]), float(row["close"]),
                        float(row["volume"]), float(row["amount"] or 0),
                    )
                )
            except (ValueError, KeyError):
                continue
    for bars in series.values():
        bars.sort(key=lambda b: b.d)
    return dict(series)


def ma(bars, period, end):
    if period <= 0 or end < period:
        return None
    return sum(b.c for b in bars[end - period:end]) / period


def avg_volume(bars, period, end):
    if end < period:
        return 0.0
    return sum(b.v for b in bars[end - period:end]) / period


def limit_of(symbol: str) -> float:
    code = symbol.split(".")[0]
    return 0.20 if code[:3] in ("300", "301", "688") else 0.10


class Pick:
    """选股条件。None / 0 表示不启用，与 Kotlin `PickRules` 的「0 = 关闭」一致。"""

    def __init__(self, lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0, chg_max=7.0,
                 pos=0.5, dist_min=6.0, dist_max=15.0, **extra):
        self.lookback, self.vol, self.vol_cap = lookback, vol, vol_cap
        self.chg_min, self.chg_max, self.pos = chg_min, chg_max, pos
        self.dist_min, self.dist_max = dist_min, dist_max
        self.extra = extra

    def get(self, key, default=0.0):
        return self.extra.get(key, default)


class Sell:
    def __init__(self, take=5.5, stop=6.0, hold=30, break_ma=0):
        self.take, self.stop, self.hold, self.break_ma = take, stop, hold, break_ma


def features(bars, i, code):
    """入场前（信号日收盘）可得的全部特征。索引 i 为信号日。"""
    b = bars[i]
    prev = bars[i - 1].c
    if prev <= 0:
        return None
    chg = (b.c / prev - 1) * PERCENT
    a20 = avg_volume(bars, 20, i + 1)
    a5 = avg_volume(bars, 5, i + 1)
    ma5, ma20, ma60 = ma(bars, 5, i + 1), ma(bars, 20, i + 1), ma(bars, 60, i + 1)
    rng = b.h - b.l
    highs = [x.h for x in bars[i - 20:i]]
    prior20 = max(highs) if highs else 0.0
    trs = []
    for k in range(i - 19, i + 1):
        if k <= 0:
            continue
        pb = bars[k - 1]
        trs.append(max(bars[k].h - bars[k].l, abs(bars[k].h - pb.c), abs(bars[k].l - pb.c)))
    atr = sum(trs) / len(trs) if trs else 0.0
    up5 = sum(1 for k in range(i - 4, i + 1) if k > 0 and bars[k].c > bars[k - 1].c)
    up10 = sum(1 for k in range(i - 9, i + 1) if k > 0 and bars[k].c > bars[k - 1].c)
    # 连续上涨天数（含当日）
    streak = 0
    k = i
    while k > 0 and bars[k].c > bars[k - 1].c:
        streak += 1
        k -= 1
    return dict(
        chg=chg,
        volr=b.v / a20 if a20 else 0.0,
        volr5=b.v / a5 if a5 else 0.0,
        dist20=(b.c / ma20 - 1) * PERCENT if ma20 else 0.0,
        dist5=(b.c / ma5 - 1) * PERCENT if ma5 else 0.0,
        dist60=(b.c / ma60 - 1) * PERCENT if ma60 else 0.0,
        pos=0.5 if rng <= 0 else (b.c - b.l) / rng,
        range_pct=rng / prev * PERCENT,
        shadow_up=(b.h - b.c) / b.c * PERCENT,
        shadow_dn=(b.c - b.l) / b.c * PERCENT,
        ret5=(b.c / bars[i - 5].c - 1) * PERCENT if i >= 5 and bars[i - 5].c else 0.0,
        ret20=(b.c / bars[i - 20].c - 1) * PERCENT if i >= 20 and bars[i - 20].c else 0.0,
        atr_pct=atr / b.c * PERCENT if b.c else 0.0,
        amount_yi=b.amt / 1e8,
        breakout=(b.c / prior20 - 1) * PERCENT if prior20 else 0.0,
        ma_gap=(ma5 / ma20 - 1) * PERCENT if ma5 and ma20 else 0.0,
        up5=up5, up10=up10, streak=streak,
        price=b.c,
        code=code,
    )


def scan(series, pick: Pick, start: date, end: date):
    out = []
    for code, bars in series.items():
        for i in range(MIN_BARS, len(bars) - 1):
            bars_i = bars[i]
            if bars_i.d < start or bars_i.d > end:
                continue
            prev = bars[i - 1].c
            if prev <= 0:
                continue
            chg = (bars_i.c / prev - 1) * PERCENT
            if chg < pick.chg_min or chg > pick.chg_max:
                continue
            hi = bars[i - pick.lookback - 1:i]
            if len(hi) < pick.lookback:
                continue
            prior_high = max(x.h for x in hi)
            if prior_high <= 0 or bars_i.c <= prior_high * 1.005:
                continue
            ma5, ma20 = ma(bars, 5, i + 1), ma(bars, 20, i + 1)
            if not ma5 or not ma20 or ma5 <= ma20:
                continue
            if pick.pos > 0:
                rng = bars_i.h - bars_i.l
                if (0.5 if rng <= 0 else (bars_i.c - bars_i.l) / rng) < pick.pos:
                    continue
            a20 = avg_volume(bars, 20, i + 1)
            if pick.vol > 0 and (a20 <= 0 or bars_i.v < a20 * pick.vol):
                continue
            if pick.vol_cap > 0 and a20 > 0 and bars_i.v > a20 * pick.vol_cap:
                continue
            dist20 = (bars_i.c / ma20 - 1) * PERCENT
            if pick.dist_min > 0 and dist20 < pick.dist_min:
                continue
            if pick.dist_max > 0 and dist20 > pick.dist_max:
                continue
            f = features(bars, i, code)
            if f is None:
                continue
            if not pass_extra(f, pick):
                continue
            out.append((code, i, f))
    return out


def pass_extra(f: dict, pick: Pick) -> bool:
    """新增维度：全部用「0 = 关闭」，与 App 参数语义一致。"""
    if pick.get("max_shadow_up", 0) > 0 and f["shadow_up"] > pick.get("max_shadow_up"):
        return False
    if pick.get("max_range", 0) > 0 and f["range_pct"] > pick.get("max_range"):
        return False
    if pick.get("max_ret5", 0) > 0 and f["ret5"] > pick.get("max_ret5"):
        return False
    if pick.get("min_ret5", 0) > 0 and f["ret5"] < pick.get("min_ret5"):
        return False
    if pick.get("max_volr5", 0) > 0 and f["volr5"] > pick.get("max_volr5"):
        return False
    if pick.get("min_amount", 0) > 0 and f["amount_yi"] < pick.get("min_amount"):
        return False
    if pick.get("max_atr", 0) > 0 and f["atr_pct"] > pick.get("max_atr"):
        return False
    if pick.get("min_atr", 0) > 0 and f["atr_pct"] < pick.get("min_atr"):
        return False
    if pick.get("max_streak", 0) > 0 and f["streak"] > pick.get("max_streak"):
        return False
    if pick.get("min_up5", 0) > 0 and f["up5"] < pick.get("min_up5"):
        return False
    if pick.get("max_up5", 0) > 0 and f["up5"] > pick.get("max_up5"):
        return False
    if pick.get("max_price", 0) > 0 and f["price"] > pick.get("max_price"):
        return False
    return True


def simulate(bars, i, sell: Sell, max_gap: float, code: str, stop_on_close=True, min_gap=0.0):
    sig = bars[i].c
    entry = bars[i + 1].o
    if entry <= 0:
        return None
    if max_gap >= 0 and entry >= sig * (1 + max_gap / PERCENT):
        return None
    if min_gap < 0 and entry > sig * (1 + min_gap / PERCENT):
        return None
    if entry >= sig * (1 + limit_of(code) * 0.95):
        return None
    take_p = entry * (1 + sell.take / PERCENT)
    stop_p = entry * (1 - sell.stop / PERCENT)
    hold = max(sell.hold, 1)
    gap_pct = (entry / sig - 1) * PERCENT
    for off in range(hold + 1):
        j = i + 1 + off
        if j >= len(bars):
            break
        b = bars[j]
        stop_hit = b.c <= stop_p if stop_on_close else b.l <= stop_p
        if stop_hit:
            exit_p = b.c if stop_on_close else stop_p
            if exit_p > 0:
                return (exit_p / entry - 1 - COST, off, "止损", gap_pct)
        if b.h >= take_p:
            return (take_p / entry - 1 - COST, off, "止盈", gap_pct)
        if sell.break_ma > 0 and off > 0:
            m = ma(bars, sell.break_ma, j + 1)
            if m and b.c < m:
                return (b.c / entry - 1 - COST, off, "破线", gap_pct)
        if off == hold:
            return (b.c / entry - 1 - COST, off, "到期", gap_pct)
    return (bars[-1].c / entry - 1 - COST, hold, "截断", gap_pct)


def run(series, picks, sell: Sell, max_gap=0.0, min_gap=0.0):
    trades = []
    for code, i, f in picks:
        r = simulate(series[code], i, sell, max_gap, code, min_gap=min_gap)
        if r is None:
            continue
        ret, off, reason, gap = r
        trades.append(dict(ret=ret, off=off, reason=reason, gap=gap,
                           day=series[code][i].d, **f))
    return trades


def stats(trades):
    if not trades:
        return dict(n=0, hit5=0.0, win=0.0, avg=0.0, days=0.0)
    rets = [t["ret"] for t in trades]
    return dict(
        n=len(rets),
        hit5=sum(1 for r in rets if r >= 0.05) / len(rets),
        win=sum(1 for r in rets if r > 0) / len(rets),
        avg=sum(rets) / len(rets),
        days=sum(t["off"] for t in trades) / len(trades),
    )


def fmt(label, s):
    return (f"| {label} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | "
            f"{s['avg']*100:+.2f}% | {s['days']:.1f} |")


def compare(trades, md):
    """赢单 vs 亏单：均值/中位数 + 单特征分位胜率。"""
    wins = [t for t in trades if t["ret"] > 0]
    loses = [t for t in trades if t["ret"] <= 0]
    md.append(f"赢单 {len(wins)} 笔 / 亏单 {len(loses)} 笔\n")
    md.append("| 特征 | 赢单均值 | 亏单均值 | 赢单中位 | 亏单中位 |")
    md.append("| --- | --- | --- | --- | --- |")
    keys = ["chg", "volr", "volr5", "dist20", "dist5", "dist60", "pos", "range_pct",
            "shadow_up", "shadow_dn", "ret5", "ret20", "atr_pct", "amount_yi",
            "breakout", "ma_gap", "up5", "up10", "streak", "gap"]
    for k in keys:
        w = [t[k] for t in wins]
        l = [t[k] for t in loses]
        md.append(f"| {k} | {statistics.mean(w):.2f} | {statistics.mean(l):.2f} | "
                  f"{statistics.median(w):.2f} | {statistics.median(l):.2f} |")
    md.append("")


def buckets(trades, key, md, cuts=None):
    """按分位切桶，看每桶的胜率/平均收益。"""
    vals = sorted(t[key] for t in trades)
    if cuts is None:
        qs = [vals[int(len(vals) * p)] for p in (0.2, 0.4, 0.6, 0.8)]
        cuts = qs
    edges = [-1e9] + list(cuts) + [1e9]
    md.append(f"| {key} 分桶 | 笔数 | ≥5% | 胜率 | 平均 |")
    md.append("| --- | --- | --- | --- | --- |")
    for lo, hi in zip(edges, edges[1:]):
        sub = [t for t in trades if lo <= t[key] < hi]
        if not sub:
            continue
        s = stats(sub)
        md.append(f"| [{lo:.1f}, {hi:.1f}) | {s['n']} | {s['hit5']*100:.1f}% | "
                  f"{s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")
    md.append("")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--md", action="store_true")
    args = ap.parse_args()
    series = load()
    start, end = date(2024, 7, 1), date(2026, 12, 4)
    md = ["# M13 收益归因与 1~4 日短线寻优\n", "口径：收盘价止损、次日开盘入场、成本 0.25%。\n"]

    base_pick = Pick()
    base_sell = Sell(5.5, 6.0, 30, 0)
    picks = scan(series, base_pick, start, end)
    trades = run(series, picks, base_sell, 0.0)
    s = stats(trades)
    md.append("## 1. M12 出厂口径复核\n")
    md.append("| 笔数 | ≥5% | 胜率 | 平均 | 平均持有 |\n| --- | --- | --- | --- | --- |")
    md.append(f"| {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% | {s['days']:.1f} |")
    md.append("")
    md.append("## 2. 赢单与亏单的差异（M12 口径）\n")
    compare(trades, md)
    for k in ("gap", "dist20", "volr", "chg", "shadow_up", "ret5", "atr_pct", "amount_yi"):
        buckets(trades, k, md)

    md.append("## 3. 1~4 日持有的出场参数\n")
    md.append("| 方案 | 笔数 | ≥5% | 胜率 | 平均 | 持有 |\n| --- | --- | --- | --- | --- | --- |")
    for hold in (1, 2, 3, 4):
        for take in (2.5, 3.0, 4.0, 5.5):
            for stop in (2.0, 3.0, 4.0):
                sell = Sell(take, stop, hold, 0)
                st = stats(run(series, picks, sell, 0.0))
                md.append(fmt(f"止盈{take}/止损{stop}/持有{hold}", st))
    md.append("")
    text = "\n".join(md)
    print(text)
    if args.md:
        OUT.parent.mkdir(parents=True, exist_ok=True)
        OUT.write_text(text, encoding="utf-8")
        print(f"wrote {OUT}")


if __name__ == "__main__":
    main()