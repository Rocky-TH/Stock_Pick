"""M12 精修：围绕扩窗搜索的头部组合，细扫出场与关键阈值，并给出「≥5% 的天花板」。

用法：
    python tools/backtest/refine_m12.py
输出：
    tests/backtest/out/m12_refine.md
"""

from __future__ import annotations

import csv
import sys
from datetime import date
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import search_m12 as S  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "tests" / "backtest" / "out" / "m12_refine.md"
CEIL = 5.25  # 扣掉 0.25% 成本后仍要 ≥5%，毛收益需 ≥5.25%


def ceiling(stocks, p: S.Params, start: date, end: date, horizon: int) -> tuple[int, int]:
    hits = total = 0
    for s in stocks:
        for i in S.signal_indexes(s, p, start, end):
            entry = s.o[i + 1]
            if entry <= 0 or entry >= s.c[i] * (1 + p.gap / 100):
                continue
            if entry >= s.c[i] * (1 + s.limit * 0.95):
                continue
            total += 1
            last = min(i + 1 + horizon, len(s.c) - 1)
            if s.h[i + 1:last + 1].max() >= entry * (1 + CEIL / 100):
                hits += 1
    return hits, total


def main() -> None:
    S.CSV_PATH = ROOT / "tests" / "backtest" / "data" / "klines_long.csv"
    stocks = S.load()
    start, end = date(2024, 7, 1), date(2026, 12, 4)
    p = S.Params(family="breakout", lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0,
                 chg_max=7.0, pos=0.5, d20_min=6.0, d20_max=15.0, d60_min=-99.0,
                 ret3_max=-99.0, gap=0.0)
    md = [f"# M12 精修（{start} ~ {end}，{len(stocks)} 只）\n",
          "基线：突破60日/量3~6倍/涨幅3~7%/分位0.5/距MA20 6~15%/追高≤0%\n",
          "## 出场细扫\n",
          "| 止盈/止损/持有/破线 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |\n"
          "| --- | --- | --- | --- | --- | --- |"]
    best = []
    for take in (5.5, 6.0, 7.0):
        for stop in (2.5, 3.0, 4.0, 5.0):
            for hold in (5, 10, 20):
                for bm in (0, 5):
                    s = S.evaluate(stocks, p, start, end, take, stop, hold, bm)
                    best.append((s["avg"], take, stop, hold, bm, s))
                    md.append(f"| {take}/{stop}/{hold}/{bm or '不限'} | {s['n']} | {s['hit5']*100:.1f}% | "
                              f"{s['win']*100:.1f}% | {s['avg']*100:+.2f}% | {s['days']:.1f} |")
    md.append("\n## 天花板：入场后最高价触及 +5.25% 的比例（同信号）\n")
    md.append("| 观察窗口 | 触及 | 占比 |\n| --- | --- | --- |")
    for h in (5, 10, 20):
        hit, tot = ceiling(stocks, p, start, end, h)
        md.append(f"| {h} 日 | {hit}/{tot} | {hit / tot * 100:.1f}% |")

    md.append("\n## 放宽阈值（提高笔数）\n")
    md.append("| 方案 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |\n| --- | --- | --- | --- | --- |")
    variants = {
        "基线": p,
        "量3~8倍": _mut(p, vol_cap=8.0),
        "量2.5~6倍": _mut(p, vol=2.5),
        "距MA20 3~15%": _mut(p, d20_min=3.0),
        "距MA20 6~99%": _mut(p, d20_max=99.0),
        "涨幅0~7%": _mut(p, chg_min=0.0),
        "突破30日": _mut(p, lookback=30),
        "追高≤1%": _mut(p, gap=1.0),
        "站上MA60": _mut(p, d60_min=0.0),
    }
    for name, q in variants.items():
        s = S.evaluate(stocks, q, start, end, 5.5, 3.0, 10, 0)
        md.append(f"| {name} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")

    md.append("\n## 分段稳定性（基线 + 止盈5.5/止损3/持有10）\n")
    md.append("| 区间 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |\n| --- | --- | --- | --- | --- |")
    for name, a, b in [("2024H2", date(2024, 7, 1), date(2024, 12, 31)),
                       ("2025H1", date(2025, 1, 1), date(2025, 6, 30)),
                       ("2025H2", date(2025, 7, 1), date(2025, 12, 31)),
                       ("2026YTD", date(2026, 1, 1), date(2026, 12, 4))]:
        s = S.evaluate(stocks, p, a, b, 5.5, 3.0, 10, 0)
        md.append(f"| {name} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")
    OUT.write_text("\n".join(md) + "\n", encoding="utf-8")
    print(f"wrote {OUT}")


def _mut(p: S.Params, **kw) -> S.Params:
    args = {k: getattr(p, k) for k in p.__slots__}
    args.update(kw)
    return S.Params(**args)


if __name__ == "__main__":
    main()