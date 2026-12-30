"""尾盘口径核对：按「收盘买入 → 次日开盘/收盘卖出」统计真实期望。

尾盘战法的真实成交是 14:35~14:55 买入（近似当日收盘），次日 9:30~10:00 卖出
（近似次日开盘）。日线回测里「次日开盘买」晚了一整夜，口径不对，这里单独算。

用法：
    python tools/backtest/tail_check.py --start 2026-07-01 --end 2026-12-25
"""

from __future__ import annotations

import argparse
import csv
import os
from collections import defaultdict

COST = 0.0025
WINDOW = 20


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=os.path.join(root, "tests/backtest/data/klines_all_a.csv"))
    parser.add_argument("--start", default="20260701")
    parser.add_argument("--end", default="20261225")
    parser.add_argument("--out", default=os.path.join(root, "tests/backtest/out/m34_tail.md"))
    args = parser.parse_args()

    series: dict[str, list[list[float]]] = defaultdict(list)
    with open(args.csv, encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            series[row["symbol"]].append([
                float(row["close"]), float(row["open"]), float(row["high"]), float(row["low"]),
                float(row["volume"]), float(row["turnover"]), float(row["pct"]),
                int(row["date"].replace("-", "")),
            ])

    buckets: dict[str, list[float]] = defaultdict(list)

    def add(name: str, value: float) -> None:
        buckets[name].append(value)

    for rows in series.values():
        rows.sort(key=lambda r: r[7])
        for i in range(WINDOW, len(rows) - 2):
            date = rows[i][7]
            if not (int(args.start) <= date <= int(args.end)):
                continue
            close = rows[i][0]
            if close <= 0:
                continue
            open_next, close_next = rows[i + 1][1], rows[i + 1][0]
            gap = open_next / close - 1.0 - COST
            hold1 = close_next / close - 1.0 - COST
            chg = rows[i][6]
            turnover = rows[i][5]
            avg_vol = sum(r[4] for r in rows[i - WINDOW + 1:i + 1]) / WINDOW
            vol_ratio = rows[i][4] / avg_vol if avg_vol > 0 else 0.0
            rng = rows[i][2] - rows[i][3]
            pos = (close - rows[i][3]) / rng if rng > 0 else 0.5

            add("收盘买·次日开盘卖（全样本）", gap)
            add("收盘买·次日收盘卖（全样本）", hold1)
            tail = 2 <= chg <= 5 and 4 <= turnover <= 12 and vol_ratio >= 1.0 and pos >= 0.7
            if tail:
                add("尾盘口径（涨2~5/换手4~12/量比>1/分位≥0.7）·次日开盘卖", gap)
                add("尾盘口径·次日收盘卖", hold1)
            tail_loose = 2 <= chg <= 6 and 2 <= turnover <= 15 and vol_ratio >= 1.0 and pos >= 0.6
            if tail_loose:
                add("宽松口径（涨2~6/换手2~15/量比>1/分位≥0.6）·次日开盘卖", gap)
                add("宽松口径·次日收盘卖", hold1)
            strong = 3 <= chg <= 7 and vol_ratio >= 1.8 and pos >= 0.75
            if strong:
                add("强势收盘（涨3~7/量≥1.8/分位≥0.75）·次日开盘卖", gap)
                add("强势收盘·次日收盘卖", hold1)

    lines = ["### 尾盘口径核对（收盘买入，扣 0.25%）", "", "| 组合 | 笔数 | 平均收益 | ≥+2.5% | ≥+5% |", "| --- | --- | --- | --- | --- |"]
    for name, rets in buckets.items():
        if not rets:
            continue
        avg = sum(rets) / len(rets)
        hit25 = sum(1 for r in rets if r >= 0.025) / len(rets)
        hit5 = sum(1 for r in rets if r >= 0.05) / len(rets)
        lines.append(f"| {name} | {len(rets)} | {avg * 100:+.2f}% | {hit25 * 100:.1f}% | {hit5 * 100:.1f}% |")
    text = "\n".join(lines) + "\n"
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
