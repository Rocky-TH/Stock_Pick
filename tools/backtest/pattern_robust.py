"""个股模式识别（稳健版）：用「训练段内部再切一刀」的方式挑模式，避免挑到只是运气好的条件。

与 pattern_lab.py 的差别只有一处，但很关键：

- `pattern_lab.py` 在 3 年训练段里挑最好的条件，然后拿后 2 年验证。问题是「挑」这个动作本身
  会过拟合训练段——电科网安就是这么翻车的：训练 68.9% / +1.35%，样本外 33.3% / -2.29%。
- 本脚本把 3 年训练段再切成 A（2021-12 ~ 2023-12）与 B（2024-01 ~ 2024-12）：
  **条件必须在 A、B 两段都为正**才算入选，按 min(A, B) 排序；C（2025-01 ~ 2026-12）
  完全留作最终检验，一次都不参与挑选。这样挑出来的条件要是还能在 C 段为正，
  说明它抓到的是这只股票反复出现的规律，而不是某一段行情的巧合。

条件只允许使用「能落到 App 选股规则字段」的方向，落地时不需要新写判定：

| 脚本特征 | App 字段 | 允许方向 |
| --- | --- | --- |
| r1 当日涨幅 | changeMinPct / changeMaxPct | 上下界都可 |
| r5 5 日涨幅 | change5MinPct / change5MaxPct | 上下界都可 |
| ma20dist 距 MA20 | ma20DistMinPct / ma20DistMaxPct | 上下界都可 |
| volr20 量比 | volumeMultiple / volumeMaxMultiple | 上下界都可 |
| streak 连涨 | maxUpStreak | 只允许上界 |
| idx_ma20 沪深300 距 MA20 | indexMa20DistMinPct | 只允许下界 |
| idx_r1 沪深300 当日 | indexChangeMinPct | 只允许下界 |

用法：python tools/backtest/pattern_robust.py
"""

from __future__ import annotations

import itertools
import os

from pattern_lab import (
    COST,
    FEATURES,
    HOLDS,
    STOPS,
    TAKES,
    WARMUP,
    enrich,
    load_bars,
    load_index,
    mean_of,
    peer_feature,
    percentile_bins,
    trade_return,
    win_rate,
)

A_END = "2023-12-29"
B_END = "2024-12-30"
WINDOW_START = "2021-12-30"
MIN_A = 25
MIN_B = 12
# 增益用「小数收益」比较：0.003 = 0.30 个百分点。
EDGE_GAIN = 0.003         # A 段相对基线的最小增益
EDGE_GAIN_ADD = 0.0015    # 叠加第二条件时要求继续提升

# 每个特征允许的方向：both / hi（只上界）/ lo（只下界）
DIRECTION = {
    "r1": "both",
    "r5": "both",
    "ma20dist": "both",
    "volr20": "both",
    "streak": "hi",
    "idx_ma20": "lo",
    "idx_r1": "lo",
}


def candidate_ranges(edges: list[float], direction: str):
    """把分位切点变成一组「上下界」条件；direction 决定保留哪些方向。"""
    bounds = [None] + list(edges) + [None]
    out = []
    for hi_index in range(len(bounds)):
        for lo_index in range(hi_index):
            lo = bounds[lo_index]
            hi = bounds[hi_index]
            if direction == "hi" and lo is not None:
                continue
            if direction == "lo" and hi is not None:
                continue
            out.append((lo, hi))
    return out


def hit(sample: dict, conds) -> bool:
    for key, lo, hi in conds:
        value = sample[key]
        if lo is not None and value <= lo:
            return False
        if hi is not None and value > hi:
            return False
    return True


def describe(conds) -> str:
    labels = dict(FEATURES)
    parts = []
    for key, lo, hi in conds:
        if lo is None:
            parts.append(f"{labels[key]} ≤ {hi:.2f}")
        elif hi is None:
            parts.append(f"{labels[key]} > {lo:.2f}")
        else:
            parts.append(f"{labels[key]} ∈ ({lo:.2f}, {hi:.2f}]")
    return " 且 ".join(parts)


def stats(samples: list[dict]):
    if not samples:
        return 0, 0.0, 0.0
    values = [s["y"] for s in samples]
    return len(values), win_rate(values), mean_of(values)


def search(train_a: list[dict], train_b: list[dict], edges_map):
    """A 段挑条件、B 段把关；两段都为正才算入选，按 min(A, B) 排序。"""
    base_a = mean_of([s["y"] for s in train_a])
    pool = {key: candidate_ranges(edges_map[key], DIRECTION[key]) for key, _ in FEATURES}

    seeds = []
    for key, _ in FEATURES:
        for lo, hi in pool[key]:
            cond = (key, lo, hi)
            chosen = [s for s in train_a if hit(s, [cond])]
            if len(chosen) < MIN_A:
                continue
            gain = mean_of([s["y"] for s in chosen]) - base_a
            if gain > EDGE_GAIN:
                seeds.append((gain, [cond], chosen))
    seeds.sort(key=lambda item: -item[0])

    # 每一步贪心都可能让 A 更好、B 更差，所以**每个前缀**都要拿 B 段复核一遍，
    # 最后按 min(A, B) 选，而不是只看贪心走到头的那一组。
    results = []
    for _, conds, chosen in seeds[:10]:
        current = list(conds)
        current_sel = chosen
        steps = [current]
        best_mean = mean_of([s["y"] for s in chosen])
        for _ in range(2):
            improved = False
            for other, _ in FEATURES:
                if any(other == c[0] for c in current):
                    continue
                for lo, hi in pool[other]:
                    cand = [s for s in current_sel if hit(s, [(other, lo, hi)])]
                    if len(cand) < MIN_A:
                        continue
                    m = mean_of([s["y"] for s in cand])
                    if m > best_mean + EDGE_GAIN_ADD:
                        current = current + [(other, lo, hi)]
                        current_sel = cand
                        best_mean = m
                        steps.append(current)
                        improved = True
                        break
                if improved:
                    break
            if not improved:
                break
        for step in steps:
            a_sel = [s for s in train_a if hit(s, step)]
            n_a, _, mean_a = stats(a_sel)
            b_sel = [s for s in train_b if hit(s, step)]
            n_b, _, mean_b = stats(b_sel)
            if n_a < MIN_A or n_b < MIN_B or mean_b <= 0.0:
                continue
            results.append({"conds": step, "min_ab": min(mean_a, mean_b), "a": mean_a, "b": mean_b})
    results.sort(key=lambda item: -item["min_ab"])
    return results


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    by_symbol = load_bars(os.path.join(root, "tests/backtest/data/pattern_5y.csv"))
    index = load_index(os.path.join(root, "tests/backtest/data/index_000300_5y.csv"))
    for rows in by_symbol.values():
        enrich(rows, index)
    peer_feature(by_symbol)

    lines = [
        "### 个股模式识别（稳健版：A 段挑 / B 段把关 / C 段检验）",
        "",
        f"A：2021-12-30 ~ {A_END}（挑条件）｜B：2024-01-01 ~ {B_END}（把关，必须为正）"
        "｜C：2025-01-01 ~ 2026-12-30（只检验，不参与挑选）",
        f"目标：次日开盘买入、持 1~4 日（止盈/止损/到期），扣双边 {COST * 100:.2f}%。",
        "",
    ]

    for symbol, rows in sorted(by_symbol.items()):
        name = rows[0]["name"]
        samples = []
        for i, row in enumerate(rows):
            if row["date"] < WINDOW_START or i < WARMUP:
                continue
            if trade_return(rows, i, 5.5, 6.0, 4) is None:
                continue
            item = {key: row[key] for key, _ in FEATURES}
            item["date"] = row["date"]
            item["y"] = trade_return(rows, i, 5.5, 6.0, 4)
            item["idx"] = i
            samples.append(item)
        part_a = [s for s in samples if s["date"] <= A_END]
        part_b = [s for s in samples if A_END < s["date"] <= B_END]
        part_c = [s for s in samples if s["date"] > B_END]
        edges_map = {key: percentile_bins([s[key] for s in part_a]) for key, _ in FEATURES}

        lines.append(f"#### {symbol} {name}")
        lines.append("")
        lines.append(
            f"- 基线：A {mean_of([s['y'] for s in part_a]) * 100:+.2f}% / "
            f"B {mean_of([s['y'] for s in part_b]) * 100:+.2f}% / "
            f"C {mean_of([s['y'] for s in part_c]) * 100:+.2f}%"
            f"（A {len(part_a)} 天 / B {len(part_b)} 天 / C {len(part_c)} 天）"
        )
        found = search(part_a, part_b, edges_map)
        if not found:
            lines.append("- 结论：A、B 两段找不到同时为正的条件，**不给该股策略**（宁可没有，也不给一条过不了关的）。")
            lines.append("")
            continue

        best = found[0]
        conds = best["conds"]
        lines.append(f"- 模式：{describe(conds)}")
        for label, part in (("A", part_a), ("B", part_b), ("C", part_c)):
            selected = [s for s in part if hit(s, conds)]
            n, wr, mean = stats(selected)
            if n == 0:
                lines.append(f"- {label}：0 次命中")
                continue
            values = [s["y"] for s in selected]
            lines.append(
                f"- {label}：{n} 次命中 / 胜率 {wr * 100:.1f}% / 平均 {mean * 100:+.2f}% / "
                f"≥3% {sum(1 for v in values if v >= 0.03) / n * 100:.0f}% / "
                f"≥5% {sum(1 for v in values if v >= 0.05) / n * 100:.0f}%"
            )
        lines.append(f"- 候选数：{len(found)} 条满足「A、B 双正」；本条为 min(A,B) 最高者 "
                     f"（A {best['a'] * 100:+.2f}% / B {best['b'] * 100:+.2f}%）。")

        hits_ab = [s for s in part_a + part_b if hit(s, conds)]
        best_sell = None
        for take, stop, hold in itertools.product(TAKES, STOPS, HOLDS):
            rets = [trade_return(rows, s["idx"], take, stop, hold) for s in hits_ab]
            rets = [r for r in rets if r is not None]
            if len(rets) < 20:
                continue
            m = mean_of(rets)
            if best_sell is None or m > best_sell[0]:
                best_sell = (m, take, stop, hold)
        if best_sell:
            _, take, stop, hold = best_sell
            for label, part in (("A+B", part_a + part_b), ("C", part_c)):
                rets = [trade_return(rows, s["idx"], take, stop, hold) for s in part if hit(s, conds)]
                rets = [r for r in rets if r is not None]
                if not rets:
                    continue
                lines.append(
                    f"- 卖出（A+B 段网格最优，{label} 复核）：止盈 {take}% / 止损 {stop}% / 持 {hold} 日 → "
                    f"{len(rets)} 笔 {win_rate(rets) * 100:.1f}% / {mean_of(rets) * 100:+.2f}%"
                )
        lines.append("")

    out = os.path.join(root, "tests/backtest/out/m35_pattern_robust.md")
    text = "\n".join(lines) + "\n"
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
