"""M13 候选矩阵：在出厂选股上逐条加过滤，配 1~4 日与中长持有两组出场，看训练/验证是否同向。"""

from __future__ import annotations

from datetime import date
from pathlib import Path

import features_m13 as F

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "tests" / "backtest" / "out" / "m13_matrix.md"

TRAIN = (date(2024, 7, 1), date(2025, 12, 31))
TEST = (date(2026, 1, 1), date(2026, 12, 4))

BASE = dict(lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0, chg_max=7.0,
            pos=0.5, dist_min=6.0, dist_max=15.0)

VARIANTS = [
    ("S0 出厂", {}),
    ("S1 +连涨≤4", dict(max_streak=4)),
    ("S2 +振幅≤8", dict(max_range=8.0)),
    ("S3 +成交额≥3亿", dict(min_amount=3.0)),
    ("S4 +5日涨幅≤15", dict(max_ret5=15.0)),
    ("S5 +上影≤4", dict(max_shadow_up=4.0)),
    ("S6 S1+S2", dict(max_streak=4, max_range=8.0)),
    ("S7 S6+S3", dict(max_streak=4, max_range=8.0, min_amount=3.0)),
    ("S8 S7+S4", dict(max_streak=4, max_range=8.0, min_amount=3.0, max_ret5=15.0)),
    ("S9 S8+S5", dict(max_streak=4, max_range=8.0, min_amount=3.0, max_ret5=15.0,
                     max_shadow_up=4.0)),
]

SELLS = [
    ("短 2.5/3/4", F.Sell(2.5, 3.0, 4, 0)),
    ("短 3/2.5/4", F.Sell(3.0, 2.5, 4, 0)),
    ("短 3/3/3", F.Sell(3.0, 3.0, 3, 0)),
    ("短 5.5/4/4", F.Sell(5.5, 4.0, 4, 0)),
    ("中 5.5/6/30", F.Sell(5.5, 6.0, 30, 0)),
]


def stat(trades, window):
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
    md = ["# M13 候选矩阵（出厂选股 + 逐条过滤）\n"]
    for label, sell in SELLS:
        md.append(f"## 出场 {label}\n")
        md.append("| 选股 | 低开要求 | 笔数 | 训练胜率 | 训练均值 | 验证胜率 | 验证均值 | ≥5% |")
        md.append("| --- | --- | --- | --- | --- | --- | --- | --- |")
        for name, extra in VARIANTS:
            kw = dict(BASE, **extra)
            picks = F.scan(series, F.Pick(**kw), TRAIN[0], TEST[1])
            for min_gap in (0.0, -0.5, -1.0):
                tr = F.run(series, picks, sell, 0.0, min_gap)
                a, b = stat(tr, TRAIN), stat(tr, TEST)
                if a["n"] + b["n"] < 25:
                    continue
                gap_txt = "无" if min_gap == 0 else f"低开 ≥{abs(min_gap):.1f}%"
                md.append(f"| {name} | {gap_txt} | {a['n'] + b['n']} | {a['win']*100:.1f}% | "
                          f"{a['avg']*100:+.2f}% | {b['win']*100:.1f}% | "
                          f"{b['avg']*100:+.2f}% | {a['hit5']*100:.1f}% |")
        md.append("")
    text = "\n".join(md)
    print(text)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding="utf-8")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()