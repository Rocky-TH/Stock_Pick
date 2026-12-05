"""M12 出场语义对比：盘中触价止损 vs 收盘价止损、以及更宽的止损。

用法：python tools/backtest/stop_mode_m12.py
输出：tests/backtest/out/m12_stop_mode.md
"""

from __future__ import annotations

import sys
from datetime import date
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import search_m12 as S  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "tests" / "backtest" / "out" / "m12_stop_mode.md"


def simulate(s: S.Stock, i: int, take: float, stop: float, hold: int, gap: float,
             stop_on_close: bool) -> tuple[float, int] | None:
    entry = s.o[i + 1]
    if entry <= 0 or entry >= s.c[i] * (1 + gap / 100):
        return None
    take_p = entry * (1 + take / 100)
    stop_p = entry * (1 - stop / 100)
    for off in range(hold + 1):
        j = i + 1 + off
        if j >= len(s.c):
            break
        if (s.c[j] if stop_on_close else s.l[j]) <= stop_p:
            exit_p = s.c[j] if stop_on_close else stop_p
            return exit_p / entry - 1 - S.COST, off
        if s.h[j] >= take_p:
            return take_p / entry - 1 - S.COST, off
        if off == hold:
            return s.c[j] / entry - 1 - S.COST, off
    return s.c[-1] / entry - 1 - S.COST, hold


def evaluate(stocks, p, start, end, take, stop, hold, gap, stop_on_close):
    trades = []
    for s in stocks:
        for i in S.signal_indexes(s, p, start, end):
            r = simulate(s, i, take, stop, hold, gap, stop_on_close)
            if r:
                trades.append((s.dates[i], r[0], r[1]))
    return S.summarize(trades)


def main() -> None:
    S.CSV_PATH = ROOT / "tests" / "backtest" / "data" / "klines_long.csv"
    stocks = S.load()
    p = S.Params(family="breakout", lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0,
                 chg_max=7.0, pos=0.5, d20_min=6.0, d20_max=15.0, d60_min=-99.0,
                 ret3_max=-99.0, gap=0.0)
    md = ["# M12 止损语义对比（2024-07 ~ 2026-12）\n",
          "| 止损语义/止盈/止损/持有 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |\n"
          "| --- | --- | --- | --- | --- | --- |"]
    rows = []
    for close_mode in (False, True):
        for stop in (4.0, 5.0, 6.0, 8.0):
            for hold in (10, 20, 30):
                s = evaluate(stocks, p, date(2024, 7, 1), date(2026, 12, 4), 5.5, stop, hold, 0.0, close_mode)
                name = "收盘价止损" if close_mode else "盘中触价止损"
                md.append(f"| {name}/5.5/{stop}/{hold} | {s['n']} | {s['hit5']*100:.1f}% | "
                          f"{s['win']*100:.1f}% | {s['avg']*100:+.2f}% | {s['days']:.1f} |")
                rows.append((s["avg"], close_mode, stop, hold, s))

    md.append("\n## 最优候选的分段稳定性\n")
    md.append("| 方案 | 区间 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |\n| --- | --- | --- | --- | --- | --- |")
    for avg, close_mode, stop, hold, _ in sorted(rows, key=lambda x: -x[0])[:3]:
        name = ("收盘价止损" if close_mode else "盘中触价止损") + f"/{stop}/{hold}"
        for label, a, b in [("2024H2", date(2024, 7, 1), date(2024, 12, 31)),
                            ("2025H1", date(2025, 1, 1), date(2025, 6, 30)),
                            ("2025H2", date(2025, 7, 1), date(2025, 12, 31)),
                            ("2026YTD", date(2026, 1, 1), date(2026, 12, 4))]:
            s = evaluate(stocks, p, a, b, 5.5, stop, hold, 0.0, close_mode)
            md.append(f"| {name} | {label} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | "
                      f"{s['avg']*100:+.2f}% |")
    OUT.write_text("\n".join(md) + "\n", encoding="utf-8")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()