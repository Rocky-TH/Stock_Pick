"""M12 诊断：Python 与 Kotlin 信号笔数对不齐时，用来看差在哪。

用法：python tools/backtest/diag_m12.py
输出：控制台打印信号数、按年分布、前 20 个信号
"""

from __future__ import annotations

import sys
from datetime import date
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import search_m12 as S  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]


def main() -> None:
    S.CSV_PATH = ROOT / "tests" / "backtest" / "data" / "klines_long.csv"
    stocks = S.load()
    print("stocks", len(stocks))
    p = S.Params(family="breakout", lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0,
                 chg_max=7.0, pos=0.5, d20_min=6.0, d20_max=15.0, d60_min=-99.0,
                 ret3_max=-99.0, gap=0.0)
    rows = []
    for s in stocks:
        for i in S.signal_indexes(s, p, date(2024, 7, 1), date(2026, 12, 4)):
            rows.append((s.code, s.dates[i]))
    print("signals", len(rows))
    by_year: dict[int, int] = {}
    for _, d in rows:
        by_year[int(str(d)[:4])] = by_year.get(int(str(d)[:4]), 0) + 1
    print("by_year", by_year)
    for r in rows[:20]:
        print(r[0], r[1])


if __name__ == "__main__":
    main()