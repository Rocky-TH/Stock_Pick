"""把关：把「模式条件」放进 App 真正的选股规则里，看它在 A/B/C 三段的实际表现。

App 的选股规则除了模式条件，还有一条绕不开的本体：收盘必须站上 MA20，且 MA5 在 MA20 上方
（`PickRules.breakoutPct` 最小值为 0，`RuleEvaluator.breakoutFailure` 会检查这两条）。
所以模式条件能不能用，要看加上这两条之后还剩多少命中、收益如何——本脚本就是干这个的。

用法：python tools/backtest/pattern_gate.py
"""

from __future__ import annotations

import os

from pattern_lab import (
    COST,
    enrich,
    load_bars,
    load_index,
    mean_of,
    trade_return,
    win_rate,
)

A_END = "2023-12-29"
B_END = "2024-12-30"
WINDOW_START = "2021-12-30"
WARMUP = 80

# 每只股票：已选定的模式条件（与 App 参数一一对应）+ 出厂卖出参数
PLAN = {
    "002281.SZ": {
        "name": "光迅科技",
        "index_ma20_min": 2.33,
    },
    "600498.SH": {
        "name": "烽火通信",
        "ma20_min": 6.13,
        "change_max": 1.17,
    },
    "600036.SH": {
        "name": "招商银行",
        "vol_max": 1.01,
        "vol_min": 0.91,
        "change_min": -1.48,
        "change_max": 0.34,
    },
    "002268.SZ": {
        "name": "电科网安",
        "index_ma20_min": 2.33,
        "change_max": 0.53,
        "ma20_min": -4.12,
    },
}

TAKE = 5.5
STOP = 6.0
HOLD = 4


def gate(row: dict, ma20: float, ma5: float, spec: dict) -> bool:
    """App 规则：先过本体（站上 MA20 且 MA5>MA20），再逐个模式条件。"""
    close = row["close"]
    if ma20 <= 0 or close <= ma20:
        return False
    if ma5 <= ma20:
        return False
    if "index_ma20_min" in spec and row["idx_ma20"] <= spec["index_ma20_min"]:
        return False
    if "index_change_min" in spec and row["idx_r1"] <= spec["index_change_min"]:
        return False
    if "ma20_min" in spec and row["ma20dist"] <= spec["ma20_min"]:
        return False
    if "ma20_max" in spec and row["ma20dist"] > spec["ma20_max"]:
        return False
    if "change_min" in spec and row["r1"] <= spec["change_min"]:
        return False
    if "change_max" in spec and row["r1"] > spec["change_max"]:
        return False
    if "vol_min" in spec and row["volr20"] <= spec["vol_min"]:
        return False
    if "vol_max" in spec and row["volr20"] > spec["vol_max"]:
        return False
    return True


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    by_symbol = load_bars(os.path.join(root, "tests/backtest/data/pattern_5y.csv"))
    index = load_index(os.path.join(root, "tests/backtest/data/index_000300_5y.csv"))
    for rows in by_symbol.values():
        enrich(rows, index)

    lines = [
        "### 个股模式策略：按 App 真实规则复核（含「站上 MA20 + MA5>MA20」本体）",
        "",
        f"卖出固定为 止盈 {TAKE}% / 止损 {STOP}% / 持 {HOLD} 日，扣双边 {COST * 100:.2f}%。",
        "A：2021-12-30~2023-12-29｜B：2024｜C：2025~2026（C 为最终检验段）。",
        "",
    ]

    for symbol, spec in PLAN.items():
        rows = by_symbol[symbol]
        close_list = [r["close"] for r in rows]
        hits = []
        for i, row in enumerate(rows):
            if row["date"] < WINDOW_START or i < WARMUP or i + 1 >= len(rows):
                continue
            ma20 = sum(close_list[i - 19:i + 1]) / 20
            ma5 = sum(close_list[i - 4:i + 1]) / 5
            if not gate(row, ma20, ma5, spec):
                continue
            ret = trade_return(rows, i, TAKE, STOP, HOLD)
            if ret is None:
                continue
            hits.append({"date": row["date"], "y": ret})

        lines.append(f"#### {symbol} {spec['name']}")
        lines.append("")
        conds = "、".join(f"{key}={value}" for key, value in spec.items() if key != "name")
        lines.append(f"- 条件：站上 MA20 且 MA5>MA20 + {conds}")
        for label, lo, hi in (("A", "", A_END), ("B", A_END, B_END), ("C", B_END, "9999")):
            part = [h for h in hits if lo < h["date"] <= hi]
            if not part:
                lines.append(f"- {label}：0 次命中")
                continue
            values = [h["y"] for h in part]
            lines.append(
                f"- {label}：{len(values)} 笔 / 胜率 {win_rate(values) * 100:.1f}% / "
                f"平均 {mean_of(values) * 100:+.2f}% / "
                f"≥3% {sum(1 for v in values if v >= 0.03) / len(values) * 100:.0f}% / "
                f"≥5% {sum(1 for v in values if v >= 0.05) / len(values) * 100:.0f}%"
            )
        lines.append("")

    out = os.path.join(root, "tests/backtest/out/m35_pattern_gate.md")
    text = "\n".join(lines) + "\n"
    with open(out, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
