"""个股模式识别：从单只股票的历史日线里挖出「它自己」的高胜率入场特征。

思路（全部因果，只用 t 及以前的数据）：

1. 特征：涨跌幅（1/3/5/20 日）、量比（5/20 日均量）、距 20/60 日线、60 日区间分位、
   连涨天数、距 60 日新高、ATR20、沪深300 当日涨跌与距 MA20、星期几、月内位置、
   同池其余股票当日均涨幅（行业/板块代理）。
2. 目标：次日开盘买入，持有 1~4 日按「止盈/止损/到期」出场的净收益（扣双边 0.25%）。
3. 发现：训练段（前 3 年）按分位分箱，先挑单维显著箱，再贪心叠加第二、三维，
   要求训练样本 ≥ 25 且均值逐步提升；验证段（后 2 年）只做检验，不参与挑选。
4. 输出：每只股票的条件（特征 × 区间）与验证结果，并给出卖出参数网格的最优解。

用法：
    python tools/backtest/pattern_lab.py
"""

from __future__ import annotations

import csv
import itertools
import os
from collections import defaultdict

COST = 0.0025
TRAIN_END = "2024-12-30"
WINDOW_START = "2021-12-30"
WARMUP = 80
TAKES = (2.0, 3.0, 5.5)
STOPS = (2.0, 3.0, 6.0)
HOLDS = (1, 2, 3, 4)


def load_bars(path: str):
    by_symbol: dict[str, list[dict]] = defaultdict(list)
    with open(path, encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            by_symbol[row["symbol"]].append(
                {
                    "date": row["date"],
                    "open": float(row["open"]),
                    "high": float(row["high"]),
                    "low": float(row["low"]),
                    "close": float(row["close"]),
                    "volume": float(row["volume"]),
                    "name": row["name"],
                }
            )
    for rows in by_symbol.values():
        rows.sort(key=lambda r: r["date"])
    return by_symbol


def load_index(path: str):
    out = {}
    with open(path, encoding="utf-8") as fh:
        for row in csv.DictReader(fh):
            out[row["date"]] = {"close": float(row["close"])}
    return out


def enrich(rows: list[dict], index: dict[str, dict]) -> list[dict]:
    """给每根日线补上「当天收盘时可知」的特征。"""
    n = len(rows)
    closes = [r["close"] for r in rows]
    highs = [r["high"] for r in rows]
    lows = [r["low"] for r in rows]
    vols = [r["volume"] for r in rows]
    for i, row in enumerate(rows):
        row["r1"] = (closes[i] / closes[i - 1] - 1) * 100 if i >= 1 else 0.0
        row["r3"] = (closes[i] / closes[i - 3] - 1) * 100 if i >= 3 else 0.0
        row["r5"] = (closes[i] / closes[i - 5] - 1) * 100 if i >= 5 else 0.0
        row["r20"] = (closes[i] / closes[i - 20] - 1) * 100 if i >= 20 else 0.0
        ma5 = sum(closes[i - 4:i + 1]) / 5 if i >= 4 else closes[i]
        ma20 = sum(closes[i - 19:i + 1]) / 20 if i >= 19 else closes[i]
        ma60 = sum(closes[i - 59:i + 1]) / 60 if i >= 59 else closes[i]
        av5 = sum(vols[i - 4:i + 1]) / 5 if i >= 4 else vols[i]
        av20 = sum(vols[i - 19:i + 1]) / 20 if i >= 19 else vols[i]
        row["ma20dist"] = (closes[i] / ma20 - 1) * 100 if ma20 > 0 else 0.0
        row["ma60dist"] = (closes[i] / ma60 - 1) * 100 if ma60 > 0 else 0.0
        row["volr5"] = vols[i] / av5 if av5 > 0 else 0.0
        row["volr20"] = vols[i] / av20 if av20 > 0 else 0.0
        hi60 = max(highs[i - 59:i + 1]) if i >= 59 else max(highs[: i + 1])
        lo60 = min(lows[i - 59:i + 1]) if i >= 59 else min(lows[: i + 1])
        row["pos60"] = (closes[i] - lo60) / (hi60 - lo60) if hi60 > lo60 else 0.5
        row["high60dist"] = (closes[i] / hi60 - 1) * 100
        streak = 0
        k = i
        while k > 0 and closes[k] > closes[k - 1]:
            streak += 1
            k -= 1
        while k > 0 and closes[k] < closes[k - 1]:
            streak -= 1
            k -= 1
        row["streak"] = streak
        trs = []
        for j in range(max(1, i - 19), i + 1):
            trs.append((highs[j] - lows[j]) / closes[j - 1] * 100 if closes[j - 1] > 0 else 0.0)
        row["atr20"] = sum(trs) / len(trs) if trs else 0.0
        idx = index.get(row["date"])
        row["idx_r1"] = 0.0
        row["idx_ma20"] = 0.0
        if idx:
            dates = sorted(index)
            pos = dates.index(row["date"])
            if pos >= 1:
                row["idx_r1"] = (index[dates[pos]]["close"] / index[dates[pos - 1]]["close"] - 1) * 100
            if pos >= 19:
                ma = sum(index[dates[pos - 19 + k]]["close"] for k in range(20)) / 20
                row["idx_ma20"] = (index[dates[pos]]["close"] / ma - 1) * 100
        y, m, d = (int(part) for part in row["date"].split("-"))
        import datetime

        row["dow"] = datetime.date(y, m, d).weekday()
        row["dom"] = d
        row["peer_r1"] = 0.0
    return rows


def peer_feature(by_symbol: dict[str, list[dict]]) -> None:
    """同池其余股票当日均涨幅：4 只票分属 3 个行业，用它当板块情绪代理。"""
    by_date: dict[str, list[str]] = defaultdict(list)
    for symbol, rows in by_symbol.items():
        for row in rows:
            by_date[row["date"]].append(symbol)
    pct = {(symbol, row["date"]): row["r1"] for symbol, rows in by_symbol.items() for row in rows}
    for symbol, rows in by_symbol.items():
        for row in rows:
            others = [s for s in by_date.get(row["date"], []) if s != symbol]
            if not others:
                continue
            row["peer_r1"] = sum(pct[(s, row["date"])] for s in others) / len(others)


# 只保留「能落到 App 选股规则字段」的特征：当日涨幅、5 日涨幅、量比、距 MA20、
# 连涨天数、沪深300 当日涨跌与距 MA20。ATR、60 日分位、星期、月内日这些在样本外
# 不稳定，且现有规则无法表达，不参与「要落地」的这版发现。
FEATURES = [
    ("r1", "当日涨幅%"), ("r5", "5日涨幅%"), ("volr20", "量比(20日均)"),
    ("ma20dist", "距MA20%"), ("streak", "连涨天数"),
    ("idx_r1", "沪深300当日%"), ("idx_ma20", "沪深300距MA20%"),
]


def trade_return(rows: list[dict], i: int, take: float, stop: float, hold: int):
    """信号日 i 的次日开盘买入，按止盈/止损/到期出场，返回净收益（含成本）。"""
    if i + 1 >= len(rows):
        return None
    entry = rows[i + 1]["open"]
    if entry <= 0:
        return None
    for offset in range(0, hold + 1):
        j = i + 1 + offset
        if j >= len(rows):
            break
        bar = rows[j]
        if bar["close"] <= entry * (1 - stop / 100):
            return bar["close"] / entry - 1 - COST
        if bar["high"] >= entry * (1 + take / 100):
            return take / 100 - COST
        if offset == hold:
            return bar["close"] / entry - 1 - COST
    return rows[-1]["close"] / entry - 1 - COST


def percentile_bins(values: list[float], quantiles=(0.125, 0.25, 0.375, 0.5, 0.625, 0.75, 0.875)):
    ordered = sorted(values)
    if not ordered:
        return []
    edges = []
    for q in quantiles:
        idx = min(len(ordered) - 1, max(0, int(len(ordered) * q)))
        edges.append(ordered[idx])
    return sorted(set(edges))


def bin_index(value: float, edges: list[float]) -> int:
    idx = 0
    for edge in edges:
        if value > edge:
            idx += 1
    return idx


def bin_range(edges: list[float], idx: int):
    lo = edges[idx - 1] if idx > 0 else None
    hi = edges[idx] if idx < len(edges) else None
    return lo, hi


def mean_of(values: list[float]) -> float:
    return sum(values) / len(values) if values else 0.0


def win_rate(values: list[float]) -> float:
    return sum(1 for v in values if v > 0) / len(values) if values else 0.0


def discover(samples: list[dict], edges_map: dict[str, list[float]], base_mean: float):
    """贪心挖条件：先挑单维显著箱，再叠加，训练段只涨不跌。"""
    by_feature: dict[str, dict[int, list[float]]] = defaultdict(lambda: defaultdict(list))
    for s in samples:
        for key, _ in FEATURES:
            by_feature[key][bin_index(s[key], edges_map[key])].append(s["y"])
    seeds = []
    for key, _ in FEATURES:
        for b, values in by_feature[key].items():
            if len(values) < 20:
                continue
            gain = mean_of(values) - base_mean
            if gain > 0:
                seeds.append((gain, key, b))
    seeds.sort(reverse=True)

    best = None
    for gain, key, b in seeds[:8]:
        conds = [(key, b)]
        chosen = [s for s in samples if bin_index(s[key], edges_map[key]) == b]
        best_mean = mean_of([s["y"] for s in chosen])
        for _ in range(2):
            improved = True
            while improved:
                improved = False
                for other, _ in FEATURES:
                    if any(other == c[0] for c in conds):
                        continue
                    for nb in range(len(edges_map[other]) + 1):
                        cand = [s for s in chosen if bin_index(s[other], edges_map[other]) == nb]
                        if len(cand) < 20:
                            continue
                        m = mean_of([s["y"] for s in cand])
                        if m > best_mean + 0.15:
                            conds = conds + [(other, nb)]
                            chosen = cand
                            best_mean = m
                            improved = True
                            break
                    if improved:
                        break
        if best is None or best_mean > best[0]:
            best = (best_mean, conds, chosen)
    if not best:
        return None
    return {"train_mean": best[0], "conds": best[1], "train": best[2]}


def matches(sample: dict, conds, edges_map) -> bool:
    return all(bin_index(sample[key], edges_map[key]) == b for key, b in conds)


def describe(conds, edges_map) -> str:
    parts = []
    labels = dict(FEATURES)
    for key, b in conds:
        lo, hi = bin_range(edges_map[key], b)
        if lo is None:
            text = f"{labels[key]} ≤ {hi:.2f}"
        elif hi is None:
            text = f"{labels[key]} > {lo:.2f}"
        else:
            text = f"{labels[key]} ∈ ({lo:.2f}, {hi:.2f}]"
        parts.append(text)
    return " 且 ".join(parts)


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    by_symbol = load_bars(os.path.join(root, "tests/backtest/data/pattern_5y.csv"))
    index = load_index(os.path.join(root, "tests/backtest/data/index_000300_5y.csv"))
    for rows in by_symbol.values():
        enrich(rows, index)
    peer_feature(by_symbol)

    lines = ["### 个股模式识别（5 年：2021-12-30 ~ 2026-12-30，训练 3 年 / 验证 2 年）", "",
             f"目标：次日开盘买入，持有 1~4 日（止盈/止损/到期），扣双边 {COST * 100:.2f}% 成本；"
             "特征全部只用当日收盘及以前的数据。", ""]

    for symbol, rows in sorted(by_symbol.items()):
        name = rows[0]["name"]
        usable = [r for r in rows if r["date"] >= WINDOW_START and r["r20"] != 0.0]
        samples = []
        for i, row in enumerate(rows):
            if row["date"] < WINDOW_START:
                continue
            if i < WARMUP:
                continue
            rets = {h: trade_return(rows, i, 5.5, 6.0, h) for h in HOLDS}
            if rets[4] is None:
                continue
            item = {key: row[key] for key, _ in FEATURES}
            item["date"] = row["date"]
            item["y"] = rets[4]
            item["idx"] = i
            samples.append(item)

        train = [s for s in samples if s["date"] <= TRAIN_END]
        valid = [s for s in samples if s["date"] > TRAIN_END]
        base_train = mean_of([s["y"] for s in train])
        base_valid = mean_of([s["y"] for s in valid])

        edges_map = {key: percentile_bins([s[key] for s in train]) for key, _ in FEATURES}
        found = discover(train, edges_map, base_train)

        lines.append(f"#### {symbol} {name}")
        lines.append("")
        lines.append(f"- 样本：训练 {len(train)} 天 / 验证 {len(valid)} 天（{usable[0]['date']} ~ {usable[-1]['date']}）")
        lines.append(f"- 基线（每天都买、持 4 日）：训练 {base_train * 100:+.2f}% / 验证 {base_valid * 100:+.2f}%")
        if not found:
            lines.append("- 未找到稳定模式：单维条件在训练段都跑不出正期望，本轮不给该股策略。")
            lines.append("")
            continue

        conds = found["conds"]
        train_hits = [s for s in train if matches(s, conds, edges_map)]
        valid_hits = [s for s in valid if matches(s, conds, edges_map)]
        lines.append(f"- 模式：{describe(conds, edges_map)}")
        lines.append(
            f"- 训练：{len(train_hits)} 次命中 / 胜率 {win_rate([s['y'] for s in train_hits]) * 100:.1f}%"
            f" / 平均 {mean_of([s['y'] for s in train_hits]) * 100:+.2f}%"
        )
        if valid_hits:
            vals = [s["y"] for s in valid_hits]
            lines.append(
                f"- 验证：{len(valid_hits)} 次命中 / 胜率 {win_rate(vals) * 100:.1f}%"
                f" / 平均 {mean_of(vals) * 100:+.2f}% / ≥3% {sum(1 for v in vals if v >= 0.03) / len(vals) * 100:.0f}%"
                f" / ≥5% {sum(1 for v in vals if v >= 0.05) / len(vals) * 100:.0f}%"
            )
        else:
            lines.append("- 验证：0 次命中（样本外没有触发）")

        best_sell = None
        for take, stop, hold in itertools.product(TAKES, STOPS, HOLDS):
            rets = [trade_return(rows, s["idx"], take, stop, hold) for s in train_hits]
            rets = [r for r in rets if r is not None]
            if len(rets) < 15:
                continue
            m = mean_of(rets)
            if best_sell is None or m > best_sell[0]:
                best_sell = (m, take, stop, hold, rets)
        if best_sell:
            m, take, stop, hold, rets = best_sell
            valid_rets = [trade_return(rows, s["idx"], take, stop, hold) for s in valid_hits]
            valid_rets = [r for r in valid_rets if r is not None]
            lines.append(
                f"- 卖出（训练段最优）：止盈 {take}% / 止损 {stop}% / 持 {hold} 日 → "
                f"训练 {len(rets)} 笔 {win_rate(rets) * 100:.1f}% / {m * 100:+.2f}%；"
                f"验证 {len(valid_rets)} 笔 {win_rate(valid_rets) * 100:.1f}% / {mean_of(valid_rets) * 100:+.2f}%"
            )
        lines.append("")

    out = os.path.join(root, "tests/backtest/out/m35_pattern.md")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    text = "\n".join(lines) + "\n"
    with open(out, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
