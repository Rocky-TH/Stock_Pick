"""在「市场温度 + 收盘位置 + 每日限仓」组合下再搜一轮，找最优可用参数。

目标不是把 ≥5% 占比刷到 90%（数据上不可能），而是在「笔数够、期望为正、回撤可接受」
三者之间取一个真实可交付的组合，并把每一档的真实数字留档。
"""

from __future__ import annotations

import argparse
import itertools
import os

from research import Config, load, market_index, run, stats


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=os.path.join(root, "tests/backtest/data/klines_2026.csv"))
    args = parser.parse_args()
    series = load(args.csv)
    index = market_index(series)

    rows = []
    for lookback, vol_mult, close_pos, market_ma, top_k in itertools.product(
            (10, 15, 20), (1.5, 2.0, 2.5), (0.5, 0.7), (0, 5), (0, 3)):
        cfg = Config(lookback=lookback, vol_mult=vol_mult, chg_min=2.0, chg_max=7.0,
                     take=5.5, stop=2.5, hold=5, close_pos=close_pos, market_ma=market_ma)
        trades = run(series, cfg, index=index, top_k=top_k)
        s = stats(trades)
        if s["n"] >= 20:
            rows.append((s, cfg, top_k))

    rows.sort(key=lambda x: (x[0]["hit5"], x[0]["avg"]), reverse=True)
    print("## 组合搜索：按「≥5% 占比」排序前 12 组\n")
    print("| 参数 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    for s, cfg, top_k in rows[:12]:
        tag = (f"L{cfg.lookback}/V{cfg.vol_mult}/P{cfg.close_pos}/M{cfg.market_ma}/K{top_k or '不限'}")
        print(f"| {tag} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")

    print("\n## 按「平均收益」排序前 8 组（笔数 ≥ 20）\n")
    print("| 参数 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    for s, cfg, top_k in sorted(rows, key=lambda x: x[0]["avg"], reverse=True)[:8]:
        tag = (f"L{cfg.lookback}/V{cfg.vol_mult}/P{cfg.close_pos}/M{cfg.market_ma}/K{top_k or '不限'}")
        print(f"| {tag} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())