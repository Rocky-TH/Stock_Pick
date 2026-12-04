"""可达性分析：哪怕参数调到极限，「≥5% 收益占比」的天花板在哪里。

三个口径：
1. 信号后 N 日内最高价触及 +5% 的比例（MFE，含未成交的理想情况）；
2. 全样本逐日买入后 N 日内触及 +5% 的比例（基准）；
3. 「不止损、一直拿到 +5% 或 -10%」时的触达率与代价。
"""

from __future__ import annotations

import argparse
import os
import statistics

from research import (Bar, Config, WARMUP, load, market_index, signal, simulate, stats, NOV_START, NOV_END)


def mfe_rate(series: dict[str, list[Bar]], cfg: Config, target: float, horizon: int,
             index: dict[str, float] | None, all_days: bool = False) -> tuple[int, float]:
    hit = total = 0
    for symbol, bars in series.items():
        for i, bar in enumerate(bars):
            if not (NOV_START <= bar.date <= NOV_END) or i + 2 >= len(bars):
                continue
            if not all_days and not signal(bars, i, cfg, index):
                continue
            entry = bars[i + 1].open
            if entry <= 0:
                continue
            total += 1
            end = min(i + 1 + horizon, len(bars) - 1)
            if max(b.high for b in bars[i + 1: end + 1]) >= entry * (1 + target):
                hit += 1
    return total, (hit / total if total else 0.0)


def hold_until(series: dict[str, list[Bar]], cfg: Config, target: float, stop: float,
               max_days: int, index: dict[str, float] | None) -> dict:
    trades = []
    for symbol, bars in series.items():
        for i, bar in enumerate(bars):
            if not (NOV_START <= bar.date <= NOV_END) or i + 2 >= len(bars):
                continue
            if not signal(bars, i, cfg, index):
                continue
            entry = bars[i + 1].open
            if entry <= 0 or entry >= bars[i].close * (1 + cfg.max_gap):
                continue
            done = False
            for j in range(i + 1, min(i + 1 + max_days, len(bars))):
                b = bars[j]
                if b.low <= entry * (1 - stop):
                    trades.append(entry * (1 - stop) / entry - 1 - 0.0025)
                    done = True
                    break
                if b.high >= entry * (1 + target):
                    trades.append(entry * (1 + target) / entry - 1 - 0.0025)
                    done = True
                    break
            if not done:
                last = bars[min(i + max_days, len(bars) - 1)]
                trades.append(last.close / entry - 1 - 0.0025)
    if not trades:
        return {"n": 0}
    return {"n": len(trades), "hit": sum(1 for r in trades if r >= target - 0.01) / len(trades),
            "avg": statistics.mean(trades), "win": sum(1 for r in trades if r > 0) / len(trades)}


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=os.path.join(root, "tests/backtest/data/klines_2026.csv"))
    args = parser.parse_args()
    series = load(args.csv)
    index = market_index(series)
    print(f"样本 {len(series)} 只\n")

    cfg = Config(lookback=10, vol_mult=2.0, chg_min=2.0, chg_max=7.0,
                 take=5.5, stop=2.5, hold=5)

    print("## 天花板：入场后 N 日内最高价触及 +5% 的比例\n")
    print("| 口径 | 信号笔数 | 5 日 | 10 日 | 20 日 |")
    print("| --- | --- | --- | --- | --- |")
    for label, use_signal in (("突破信号", True), ("全样本逐日（基准）", False)):
        n5, r5 = mfe_rate(series, cfg, 0.05, 5, index, all_days=not use_signal)
        _, r10 = mfe_rate(series, cfg, 0.05, 10, index, all_days=not use_signal)
        _, r20 = mfe_rate(series, cfg, 0.05, 20, index, all_days=not use_signal)
        print(f"| {label} | {n5} | {r5*100:.1f}% | {r10*100:.1f}% | {r20*100:.1f}% |")

    print("\n## 换出场规则（信号相同，只改止盈/止损/持有）\n")
    print("| 出场 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    variants = [
        ("TP5.5 / SL2.5 / 5日", Config(**{**cfg.__dict__, "take": 5.5, "stop": 2.5, "hold": 5})),
        ("TP5.5 / SL3.0 / 3日", Config(**{**cfg.__dict__, "take": 5.5, "stop": 3.0, "hold": 3})),
        ("TP5.5 / SL3.0 / 10日", Config(**{**cfg.__dict__, "take": 5.5, "stop": 3.0, "hold": 10})),
        ("TP8.0 / SL4.0 / 20日", Config(**{**cfg.__dict__, "take": 8.0, "stop": 4.0, "hold": 20})),
        ("TP5.5 / SL10 / 60日不止损", Config(**{**cfg.__dict__, "take": 5.5, "stop": 10.0, "hold": 60})),
    ]
    for label, c in variants:
        s = stats(run_safe(series, c, index))
        if s["n"]:
            print(f"| {label} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")

    print("\n## 市场温度过滤（等权指数在 N 日线上方才开仓）\n")
    print("| 市场过滤 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    for n in (0, 5, 20, 60):
        c = Config(**{**cfg.__dict__, "market_ma": n})
        s = stats(run_safe(series, c, index))
        if s["n"]:
            label = "不过滤" if n == 0 else f"指数在 {n} 日线上方"
            print(f"| {label} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")

    print("\n## 收盘位置过滤（信号日收盘在当日振幅的分位）\n")
    print("| 收盘分位 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    for pos in (0.0, 0.5, 0.7):
        c = Config(**{**cfg.__dict__, "close_pos": pos})
        s = stats(run_safe(series, c, index))
        if s["n"]:
            print(f"| {pos:.1f} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | {s['avg']*100:+.2f}% |")

    print("\n## 不设时间止损、一路拿到目标（衡量「90% 达标」需要什么代价）\n")
    print("| 出场 | 笔数 | 触达 +5.5% | 胜率 | 平均收益 |")
    print("| --- | --- | --- | --- | --- |")
    for stop in (5.0, 10.0, 20.0):
        r = hold_until(series, cfg, 0.055, stop / 100.0, 60, index)
        if r.get("n"):
            print(f"| TP5.5 / SL{stop:.0f} / 最长60日 | {r['n']} | {r['hit']*100:.1f}% | "
                  f"{r['win']*100:.1f}% | {r['avg']*100:+.2f}% |")
    return 0


def run_safe(series, cfg, index):
    from research import run
    return run(series, cfg, index=index)


if __name__ == "__main__":
    raise SystemExit(main())