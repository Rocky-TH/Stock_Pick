"""最终策略评估：11 月调参、10 月样本外、逐周稳定性，全部用沪深300 5 日线做市场闸门。

用法：
    python tools/backtest/final_eval.py
"""

from __future__ import annotations

import argparse
import os
import statistics

from research import (Config, NOV_END, NOV_START, WARMUP, load, load_index, run, signal, simulate, stats)


def weekly(trades: list[dict]) -> list[tuple[str, int, float, float]]:
    """按自然周汇总：笔数、≥5% 占比、平均收益。"""
    buckets: dict[str, list[dict]] = {}
    for t in trades:
        date = t.get("date", "")
        if not date:
            continue
        # 2026-11-02 → 第 1 周；粗略按「日/7」分桶即可反映节奏
        day = int(date[8:10])
        week = f"第{(day - 1) // 7 + 1}周"
        buckets.setdefault(week, []).append(t)
    out = []
    for week in sorted(buckets):
        items = buckets[week]
        rets = [t["ret"] for t in items]
        out.append((week, len(rets), sum(1 for r in rets if r >= 0.05) / len(rets), statistics.mean(rets)))
    return out


def print_stats(label: str, trades: list[dict]) -> None:
    s = stats(trades)
    if not s["n"]:
        print(f"| {label} | 0 | - | - | - |")
        return
    print(f"| {label} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=os.path.join(root, "tests/backtest/data/klines_2026.csv"))
    parser.add_argument("--index", default=os.path.join(root, "tests/backtest/data/index_000300.csv"))
    args = parser.parse_args()

    series = load(args.csv)
    index = load_index(args.index)
    print(f"样本 {len(series)} 只，指数 {len(index)} 个交易日\n")

    final = Config(lookback=15, vol_mult=2.0, chg_min=2.0, chg_max=7.0,
                   take=5.5, stop=2.5, hold=5, close_pos=0.7, market_ma=5)
    no_market = Config(**{**final.__dict__, "market_ma": 0})
    no_pos = Config(**{**final.__dict__, "close_pos": 0.0})

    print("## 11 月（调参窗口）\n")
    print("| 口径 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    print_stats("最终策略（指数5日线+收盘分位0.7）", run(series, final, index=index))
    print_stats("仅指数闸门", run(series, no_pos, index=index))
    print_stats("两个过滤都不要", run(series, no_market, index=index))
    print_stats("最终策略 + 每日限 3 只", run(series, final, index=index, top_k=3))

    print("\n## 10 月（样本外，同参数）\n")
    print("| 口径 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    print_stats("最终策略", run(series, final, start="2026-10-01", end="2026-10-31", index=index))
    print_stats("两个过滤都不要", run(series, no_market, start="2026-10-01", end="2026-10-31", index=index))

    print("\n## 11 月逐周（最终策略）\n")
    print("| 周 | 笔数 | ≥5% 占比 | 平均收益 |")
    print("| --- | --- | --- | --- |")
    for week, n, hit, avg in weekly(run(series, final, index=index, top_k=3)):
        print(f"| {week} | {n} | {hit*100:.1f}% | {avg*100:+.2f}% |")

    print("\n## 出场原因分布（最终策略 + 限 3 只）\n")
    trades = run(series, final, index=index, top_k=3)
    by_reason: dict[str, list[float]] = {}
    for t in trades:
        by_reason.setdefault(t["reason"], []).append(t["ret"])
    print("| 出场 | 笔数 | 平均收益 |")
    print("| --- | --- | --- |")
    for reason, rets in sorted(by_reason.items(), key=lambda x: -len(x[1])):
        print(f"| {reason} | {len(rets)} | {statistics.mean(rets)*100:+.2f}% |")

    print("\n## 信号后最大有利波动（MFE）分布，用于说明 90% 目标为何不可达\n")
    for horizon in (5, 10, 20):
        hits = total = 0
        for symbol, bars in series.items():
            for i, bar in enumerate(bars):
                if not (NOV_START <= bar.date <= NOV_END) or i + 2 >= len(bars):
                    continue
                if not signal(bars, i, final, index):
                    continue
                entry = bars[i + 1].open
                end = min(i + 1 + horizon, len(bars) - 1)
                total += 1
                if entry > 0 and max(b.high for b in bars[i + 1: end + 1]) >= entry * 1.05:
                    hits += 1
        print(f"- {horizon} 日内触及 +5%：{hits}/{total} = {hits / total * 100:.1f}%" if total else "- 无信号")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())