"""市场基线：不同「信号日特征 → 次日开盘买入」组合的真实期望收益。

回答两个问题：
1. 2026 下半年「次日开盘买、持 1~2 日」本身是不是负期望（市场基线）；
2. 哪些当日特征（涨幅区间、量能倍数、收盘分位、是否新高）能把期望拉正。

只用标准库，输出 Markdown 表。
用法：
    python tools/backtest/market_edges.py --start 2026-07-01 --end 2026-12-25
"""

from __future__ import annotations

import argparse
import csv
import os
from collections import defaultdict

COST = 0.0025
WINDOW = 20


def pct(x: float) -> str:
    return f"{x * 100:+.2f}%"


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=os.path.join(root, "tests/backtest/data/klines_all_a.csv"))
    parser.add_argument("--start", default="2026-07-01")
    parser.add_argument("--end", default="2026-12-25")
    parser.add_argument("--out", default=os.path.join(root, "tests/backtest/out/m34_market.md"))
    args = parser.parse_args()

    series: dict[str, list[list[float]]] = defaultdict(list)
    with open(args.csv, encoding="utf-8") as fh:
        reader = csv.DictReader(fh)
        for row in reader:
            series[row["symbol"]].append([
                float(row["close"]), float(row["open"]), float(row["high"]), float(row["low"]),
                float(row["volume"]), float(row["turnover"]), float(row["pct"]), float(row["date"].replace("-", "")),
            ])

    buckets: dict[str, list[float]] = defaultdict(list)

    def add(name: str, ret: float) -> None:
        buckets[name].append(ret)

    for sym, rows in series.items():
        rows.sort(key=lambda r: r[7])
        n = len(rows)
        for i in range(WINDOW, n - 2):
            date = int(rows[i][7])
            if not (int(args.start.replace("-", "")) <= date <= int(args.end.replace("-", ""))):
                continue
            close, open_next, close_next, close_next2 = rows[i][0], rows[i + 1][1], rows[i + 1][0], rows[i + 2][0]
            if close <= 0 or open_next <= 0:
                continue
            gap = open_next / close - 1.0
            entry = open_next
            ret1 = close_next / entry - 1.0 - COST
            ret2 = close_next2 / entry - 1.0 - COST
            chg = rows[i][6]
            avg_vol = sum(r[4] for r in rows[i - WINDOW + 1:i + 1]) / WINDOW
            vol_ratio = rows[i][4] / avg_vol if avg_vol > 0 else 0.0
            prior_high = max(r[2] for r in rows[i - WINDOW + 1:i])
            new_high = close > prior_high
            rng = rows[i][2] - rows[i][3]
            pos = (close - rows[i][3]) / rng if rng > 0 else 0.5

            add("全部样本", ret1)
            if chg < -3:
                add("涨幅 <-3%", ret1)
                add("涨幅 <-3%·持2日", ret2)
            elif chg < 0:
                add("涨幅 -3%~0", ret1)
                add("涨幅 -3%~0·持2日", ret2)
            elif chg <= 2:
                add("涨幅 0~2%", ret1)
                add("涨幅 0~2%·持2日", ret2)
            elif chg <= 5:
                add("涨幅 2~5%", ret1)
                add("涨幅 2~5%·持2日", ret2)
            elif chg <= 9.5:
                add("涨幅 5~9.5%", ret1)
                add("涨幅 5~9.5%·持2日", ret2)
            else:
                add("涨幅 ≥9.5%(涨停)", ret1)
                add("涨幅 ≥9.5%(涨停)·持2日", ret2)

            for label, cond in (
                ("量能≥1.2倍", vol_ratio >= 1.2),
                ("量能≥2倍", vol_ratio >= 2.0),
                ("量能≥3倍", vol_ratio >= 3.0),
                ("20日新高", new_high),
                ("收盘分位≥0.8", pos >= 0.8),
                ("量能≥1.5倍+新高", vol_ratio >= 1.5 and new_high),
                ("量能≥1.5倍+分位≥0.7", vol_ratio >= 1.5 and pos >= 0.7),
                ("涨幅2~5+量能1.2~3+分位≥0.7", 2 <= chg <= 5 and 1.2 <= vol_ratio <= 3 and pos >= 0.7),
            ):
                if cond:
                    add(label, ret1)
                    add(label + "·持2日", ret2)

            add("隔夜跳空(开盘/昨收)", gap)

    lines = [
        "### 市场基线：信号日特征 → 次日开盘买入（扣 0.25% 成本）",
        "",
        "| 组合 | 笔数 | 平均收益 | 胜率 |",
        "| --- | --- | --- | --- |",
    ]
    for name, rets in buckets.items():
        if name.startswith("涨幅 ") and not name.startswith("涨幅 <") and "·" not in name:
            continue
        if not rets:
            continue
        avg = sum(rets) / len(rets)
        win = sum(1 for r in rets if r > 0) / len(rets)
        lines.append(f"| {name} | {len(rets)} | {pct(avg)} | {win * 100:.1f}% |")
    text = "\n".join(lines) + "\n"
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
