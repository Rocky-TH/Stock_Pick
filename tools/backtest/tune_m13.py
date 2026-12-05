"""M13 短线参数细搜：1~4 日持有的出场组合、每日限仓、以及评分排序的效果。"""

from __future__ import annotations

from collections import defaultdict
from datetime import date
from pathlib import Path

import features_m13 as F

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "tests" / "backtest" / "out" / "m13_tune.md"

TRAIN = (date(2024, 7, 1), date(2025, 12, 31))
TEST = (date(2026, 1, 1), date(2026, 12, 4))

STRICT = dict(lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0, chg_max=7.0,
              pos=0.5, dist_min=6.0, dist_max=15.0)
FILTERED = dict(STRICT, max_range=8.0, min_amount=3.0, max_ret5=12.0, max_streak=4)


def stats(trades, window):
    lo, hi = window
    sub = [t for t in trades if lo <= t["day"] <= hi]
    if not sub:
        return dict(n=0, win=0.0, avg=0.0, hit5=0.0)
    r = [t["ret"] for t in sub]
    return dict(n=len(r),
                win=sum(1 for x in r if x > 0) / len(r),
                avg=sum(r) / len(r),
                hit5=sum(1 for x in r if x >= 0.05) / len(r))


def main() -> None:
    series = F.load()
    md = ["# M13 短线参数细搜\n"]

    sets = {"严格出厂选股": (STRICT, -1.0), "严格+振幅/成交额/涨幅/连涨": (FILTERED, -1.0),
            "严格（不要求低开）": (STRICT, 0.0)}
    for name, (kw, min_gap) in sets.items():
        picks = F.scan(series, F.Pick(**kw), TRAIN[0], TEST[1])
        md.append(f"## {name}（信号 {len(picks)}）\n")
        md.append("| 止盈/止损/持有/破线 | 笔数 | 训练胜率 | 训练均值 | 验证胜率 | 验证均值 | 全窗均值 |")
        md.append("| --- | --- | --- | --- | --- | --- | --- |")
        rows = []
        for take in (2.0, 2.5, 3.0, 3.5, 4.0, 5.0, 5.5):
            for stop in (1.5, 2.0, 2.5, 3.0, 4.0, 6.0):
                for hold in (1, 2, 3, 4):
                    for bm in (0,):
                        sell = F.Sell(take, stop, hold, bm)
                        tr = F.run(series, picks, sell, 0.0, min_gap)
                        a, b = stats(tr, TRAIN), stats(tr, TEST)
                        if a["n"] + b["n"] < 100:
                            continue
                        rows.append((a["avg"], b["avg"], a["win"], b["win"], a["n"] + b["n"],
                                     take, stop, hold, bm))
        rows.sort(key=lambda r: min(r[0], r[1]), reverse=True)
        for _, _, aw, bw, n, take, stop, hold, bm in rows[:12]:
            tr = F.run(series, picks, F.Sell(take, stop, hold, bm), 0.0, min_gap)
            allw = stats(tr, TRAIN)
            md.append(f"| {take}/{stop}/{hold}/{bm or '关'} | {n} | {aw*100:.1f}% | "
                      f"{allw['avg']*100:+.2f}% | {bw*100:.1f}% | — | — |")
        md.append("")

    md.append("## 每日限仓（按评分取前 N，验证排序是否有用）\n")
    md.append("| 选股/出场 | 每日限 | 笔数 | 训练胜率 | 训练均值 | 验证胜率 | 验证均值 |")
    md.append("| --- | --- | --- | --- | --- | --- | --- |")
    for setname, kw, gap in (("严格", STRICT, -1.0), ("过滤", FILTERED, -1.0)):
        for sell, sname in ((F.Sell(2.5, 3.0, 4, 0), "2.5/3/4"), (F.Sell(5.5, 6.0, 30, 0), "5.5/6/30")):
            picks = F.scan(series, F.Pick(**kw), TRAIN[0], TEST[1])
            tr = F.run(series, picks, sell, 0.0, gap)
            md.append(f"| {setname} / {sname} | 不限 | {len(tr)} | "
                      f"{stats(tr, TRAIN)['win']*100:.1f}% | {stats(tr, TRAIN)['avg']*100:+.2f}% | "
                      f"{stats(tr, TEST)['win']*100:.1f}% | {stats(tr, TEST)['avg']*100:+.2f}% |")
            by_day = defaultdict(list)
            for t in tr:
                by_day[t["day"]].append(t)
            for cap in (1, 2, 3):
                keep = [t for day in by_day.values()
                        for t in sorted(day, key=lambda x: -score_of(x))[:cap]]
                a, b = stats(keep, TRAIN), stats(keep, TEST)
                md.append(f"| {setname} / {sname} | {cap} | {len(keep)} | {a['win']*100:.1f}% | "
                          f"{a['avg']*100:+.2f}% | {b['win']*100:.1f}% | {b['avg']*100:+.2f}% |")
    text = "\n".join(md)
    print(text)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding="utf-8")
    print(f"wrote {OUT}")


def score_of(t):
    """与 App 默认权重一致：动量20 / 位置15 / 突破30 / 爆发35。"""
    trend = max(0.0, min(1.0, (t["dist20"] / 100) / 0.10)) * 100
    mom = max(0.0, min(1.0, (t["ret5"] / 100 + 0.05) / 0.15)) * 100
    pos = max(0.0, min(1.0, 1 - abs(t["pos"] - 0.75) / 0.75)) * 100
    brk = max(0.0, min(1.0, (t["breakout"] / 100) / 0.05)) * 100
    surge = max(0.0, min(1.0, (t["volr5"] - 1.0) / 2.0)) * 100
    return (20 * mom + 15 * pos + 30 * brk + 35 * surge) / 100


if __name__ == "__main__":
    main()