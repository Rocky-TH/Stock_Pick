"""大盘环境闸门验证：同一组信号，在「沪深300 站上/跌破 MA20」两档环境下的真实收益。

用法：
    python tools/backtest/regime_check.py
    python tools/backtest/regime_check.py --csv tests/backtest/data/klines_all_a.csv --start 2026-07-01 --end 2026-12-25 --out tests/backtest/out/m34_regime_a.md
"""

from __future__ import annotations

import argparse
import csv
import os
from collections import defaultdict

COST = 0.0025


def load_series(path: str) -> dict[str, list[list[float]]]:
    out: dict[str, list[list[float]]] = defaultdict(list)
    with open(path, encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            out[row["symbol"]].append([
                float(row["open"]), float(row["high"]), float(row["low"]), float(row["close"]),
                float(row["volume"]), int(row["date"].replace("-", "")), float(row["pct"]),
            ])
    for rows in out.values():
        rows.sort(key=lambda r: r[5])
    return out


def index_regime(path: str) -> dict[str, bool]:
    series = load_series(path)
    rows = series["000300.SH"]
    closes = [r[3] for r in rows]
    regime: dict[str, bool] = {}
    for i, row in enumerate(rows):
        if i < 19:
            continue
        ma20 = sum(closes[i - 19:i + 1]) / 20
        regime[str(row[5])] = closes[i] > ma20
    return regime


def simulate(rows: list[list[float]], signal_index: int, take: float, stop: float, hold: int):
    if signal_index + 1 >= len(rows):
        return None
    entry = rows[signal_index + 1][0]
    if entry <= 0:
        return None
    take_price = entry * (1 + take / 100)
    stop_price = entry * (1 - stop / 100)
    for offset in range(0, hold + 1):
        idx = signal_index + 1 + offset
        if idx >= len(rows):
            break
        bar = rows[idx]
        if bar[3] <= stop_price:
            return bar[3] / entry - 1 - COST
        if bar[1] >= take_price:
            return take / 100 - COST
        if offset == hold:
            return bar[3] / entry - 1 - COST
    return rows[-1][3] / entry - 1 - COST


def signals_of(rows: list[list[float]], spec: dict):
    out = []
    for i in range(60, len(rows) - 1):
        close = rows[i][3]
        chg = rows[i][6]
        avg_vol = sum(r[4] for r in rows[i - 19:i + 1]) / 20
        vol_ratio = rows[i][4] / avg_vol if avg_vol > 0 else 0
        prior_high = max(r[1] for r in rows[i - spec.get("lookback", 60):i])
        ma20 = sum(r[3] for r in rows[i - 19:i + 1]) / 20
        dist = (close / ma20 - 1) * 100
        streak = 0
        k = i
        while k > 0 and rows[k][3] > rows[k - 1][3]:
            streak += 1
            k -= 1
        rng = rows[i][1] - rows[i][2]
        pos = (close - rows[i][2]) / rng if rng > 0 else 0.5
        if not (spec["vol_min"] <= vol_ratio <= spec["vol_max"]):
            continue
        if not (close > prior_high * (1 + spec["breakout"] / 100)):
            continue
        if not (spec["chg_min"] <= chg <= spec["chg_max"]):
            continue
        if pos < spec["pos"] or not (spec["dist_min"] <= dist <= spec["dist_max"]):
            continue
        if spec["streak"] and streak > spec["streak"]:
            continue
        out.append(i)
    return out


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--csv", default=os.path.join(root, "tests/backtest/data/klines_long.csv"))
    parser.add_argument("--index", default=os.path.join(root, "tests/backtest/data/index_000300_full.csv"))
    parser.add_argument("--start", default="")
    parser.add_argument("--end", default="")
    parser.add_argument("--out", default=os.path.join(root, "tests/backtest/out/m34_regime.md"))
    args = parser.parse_args()
    window_start = int(args.start.replace("-", "")) if args.start else 0
    window_end = int(args.end.replace("-", "")) if args.end else 99999999

    regime = index_regime(args.index)
    series = load_series(args.csv)
    specs = {
        "出厂·放量突破（3~6倍/3~7%/0.5/6~15）+5.5/6/30": (
            dict(vol_min=3, vol_max=6, breakout=0.5, chg_min=3, chg_max=7, pos=0.5,
                 dist_min=6, dist_max=15, streak=4), 5.5, 6, 30),
        "优化·60日新高（1.8~6倍/2~6%/0.75/0~10）+5.5/6/30": (
            dict(vol_min=1.8, vol_max=6, breakout=0.5, chg_min=2, chg_max=6, pos=0.75,
                 dist_min=0, dist_max=10, streak=4), 5.5, 6, 30),
    }
    lines = ["### 大盘环境闸门（沪深300 MA20）", "",
             f"样本 `{os.path.basename(args.csv)}`，窗口 {args.start or '全区间'} ~ {args.end or '全区间'}，双边成本 0.25%",
             "", "| 口径 | 环境 | 笔数 | 胜率 | 平均收益 | ≥+2.5% | ≥+5% |", "| --- | --- | --- | --- | --- | --- | --- |"]
    for name, (spec, take, stop, hold) in specs.items():
        buckets: dict[str, list[float]] = defaultdict(list)
        for rows in series.values():
            for i in signals_of(rows, spec):
                day = rows[i][5]
                if day < window_start or day > window_end:
                    continue
                ret = simulate(rows, i, take, stop, hold)
                if ret is None:
                    continue
                state = regime.get(str(day))
                if state is None:
                    continue
                buckets["MA20上方" if state else "MA20下方"].append(ret)
        for label in ("MA20上方", "MA20下方"):
            rets = buckets[label]
            if not rets:
                lines.append(f"| {name} | {label} | 0 | - | - | - | - |")
                continue
            avg = sum(rets) / len(rets)
            win = sum(1 for r in rets if r > 0) / len(rets)
            hit25 = sum(1 for r in rets if r >= 0.025) / len(rets)
            hit5 = sum(1 for r in rets if r >= 0.05) / len(rets)
            lines.append(
                f"| {name} | {label} | {len(rets)} | {win * 100:.1f}% | {avg * 100:+.2f}% | "
                f"{hit25 * 100:.1f}% | {hit5 * 100:.1f}% |",
            )
    text = "\n".join(lines) + "\n"
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
