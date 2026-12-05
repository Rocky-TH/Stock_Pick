"""M13 归因与寻优：赢单/亏单差异、入场过滤、1~4 日短线参数、评分权重。

数据：tests/backtest/data/klines_long.csv（1012 只，2024-04-17 ~ 2026-12-04）
口径：次日开盘入场、追高闸门取买入规则、收盘价止损、止盈按盘中最高价、成本 0.25%
切分：训练 2024-07-01 ~ 2025-12-31，验证 2026-01-01 ~ 2026-12-04

用法：
    python tools/backtest/analyze_m13.py            # 控制台
    python tools/backtest/analyze_m13.py --md       # 写 tests/backtest/out/m13_analysis.md
"""

from __future__ import annotations

import argparse
import random
import statistics
from datetime import date
from pathlib import Path

import features_m13 as F

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "tests" / "backtest" / "out" / "m13_analysis.md"

TRAIN = (date(2024, 7, 1), date(2025, 12, 31))
TEST = (date(2026, 1, 1), date(2026, 12, 4))

# 宽松样本：只要突破新高 + 量能 2 倍 + 涨幅，用来做统计归因（样本量足够大）
LOOSE = dict(lookback=60, vol=2.0, vol_cap=0.0, chg_min=3.0, chg_max=9.5,
             pos=0.0, dist_min=0.0, dist_max=0.0)
STRICT = dict(lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0, chg_max=7.0,
              pos=0.5, dist_min=6.0, dist_max=15.0)


def subset(trades, window):
    lo, hi = window
    return [t for t in trades if lo <= t["day"] <= hi]


def measure(trades, window=None):
    sub = subset(trades, window) if window else trades
    if not sub:
        return dict(n=0, win=0.0, avg=0.0)
    rets = [t["ret"] for t in sub]
    return dict(n=len(rets),
                win=sum(1 for r in rets if r > 0) / len(rets),
                avg=sum(rets) / len(rets))


def evaluate(series, pick_kwargs, sell, min_gap, trades_cache, label):
    """按过滤条件重扫一遍，返回 train/test 指标。"""
    key = (tuple(sorted(pick_kwargs.items())), sell.take, sell.stop, sell.hold, min_gap)
    if key not in trades_cache:
        picks = F.scan(series, F.Pick(**pick_kwargs), TRAIN[0], TEST[1])
        trades_cache[key] = F.run(series, picks, sell, 0.0, min_gap)
    tr = trades_cache[key]
    a, b = measure(tr, TRAIN), measure(tr, TEST)
    return dict(label=label, n=a["n"] + b["n"], train=a, test=b)


def line(r):
    return (f"| {r['label']} | {r['n']} | {r['train']['win']*100:.1f}% | "
            f"{r['train']['avg']*100:+.2f}% | {r['test']['win']*100:.1f}% | "
            f"{r['test']['avg']*100:+.2f}% |")


HEADER = ("| 条件 | 笔数 | 训练胜率 | 训练均值 | 验证胜率 | 验证均值 |\n"
          "| --- | --- | --- | --- | --- | --- |")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--md", action="store_true")
    args = ap.parse_args()
    series = F.load()
    md: list[str] = []
    md.append("# M13 归因与短线寻优\n")
    md.append("训练 2024-07 ~ 2025-12，验证 2026-01 ~ 2026-12；收盘价止损、成本 0.25%。\n")

    def run_all(pick_kwargs, sell, min_gap=0.0):
        picks = F.scan(series, F.Pick(**pick_kwargs), TRAIN[0], TEST[1])
        return F.run(series, picks, sell, 0.0, min_gap)

    # ---------- 1. 宽松样本上的赢/亏差异 ----------
    short = F.Sell(take=2.5, stop=3.0, hold=4, break_ma=0)
    long_ = F.Sell(take=5.5, stop=6.0, hold=30, break_ma=0)
    t_short = run_all(LOOSE, short)
    t_long = run_all(LOOSE, long_)
    md.append("## 1. 宽松样本（突破新高 + 量能≥2 倍 + 涨幅 3~9.5%）\n")
    md.append(f"短线口径 {short.take}/{short.stop}/{short.hold}：{len(t_short)} 笔，"
              f"胜率 {measure(t_short)['win']*100:.1f}%，均值 {measure(t_short)['avg']*100:+.2f}%\n")
    wins = [t for t in t_short if t["ret"] > 0]
    loses = [t for t in t_short if t["ret"] <= 0]
    md.append(f"赢单 {len(wins)} / 亏单 {len(loses)}\n")
    md.append("| 特征 | 赢单均值 | 亏单均值 | 差 | 赢单中位 | 亏单中位 |")
    md.append("| --- | --- | --- | --- | --- | --- |")
    keys = ["chg", "volr", "volr5", "dist20", "dist5", "dist60", "pos", "range_pct",
            "shadow_up", "shadow_dn", "ret5", "ret20", "atr_pct", "amount_yi",
            "breakout", "ma_gap", "up5", "streak", "gap", "price"]
    diffs = []
    for k in keys:
        w = [t[k] for t in wins]
        l = [t[k] for t in loses]
        d = statistics.mean(w) - statistics.mean(l)
        diffs.append((abs(d), k))
        md.append(f"| {k} | {statistics.mean(w):.2f} | {statistics.mean(l):.2f} | {d:+.2f} | "
                  f"{statistics.median(w):.2f} | {statistics.median(l):.2f} |")
    md.append("")
    md.append("差异最大的特征：" + "、".join(k for _, k in sorted(diffs, reverse=True)[:6]) + "\n")

    # ---------- 2. 单条件过滤（短线口径） ----------
    md.append("## 2. 单条件过滤（短线 2.5/3/4）\n")
    md.append(HEADER)
    md.append(line(evaluate(series, LOOSE, short, 0.0, {}, "基线（不过滤）")))
    cands = [
        ("开盘必须低于昨收 0.5%", dict(max_gap=None), -0.5),
        ("开盘必须低于昨收 1.0%", dict(max_gap=None), -1.0),
        ("上影线 ≤ 3%", dict(max_shadow_up=3.0), 0.0),
        ("振幅 ≤ 8%", dict(max_range=8.0), 0.0),
        ("振幅 ≤ 6%", dict(max_range=6.0), 0.0),
        ("5 日涨幅 ≤ 12%", dict(max_ret5=12.0), 0.0),
        ("5 日涨幅 ≤ 8%", dict(max_ret5=8.0), 0.0),
        ("5 日涨幅 ≥ 6%", dict(min_ret5=6.0), 0.0),
        ("成交额 ≥ 3 亿", dict(min_amount=3.0), 0.0),
        ("成交额 ≥ 6 亿", dict(min_amount=6.0), 0.0),
        ("ATR ≤ 3.0%", dict(max_atr=3.0), 0.0),
        ("ATR 2.0~3.5%", dict(min_atr=2.0, max_atr=3.5), 0.0),
        ("连涨 ≤ 3 天", dict(max_streak=3), 0.0),
        ("连涨 ≤ 4 天", dict(max_streak=4), 0.0),
        ("5 日内上涨 ≤ 4 天", dict(max_up5=4), 0.0),
        ("股价 ≤ 30 元", dict(max_price=30.0), 0.0),
    ]
    cache = {((tuple(sorted(LOOSE.items())), short.take, short.stop, short.hold, 0.0)):
             t_short}
    for label, extra, gap in cands:
        kw = dict(LOOSE)
        kw.update(extra)
        # max_gap=None 只是占位，避免被当成过滤字段
        kw.pop("max_gap", None)
        md.append(line(evaluate(series, kw, short, gap, cache, label)))
    md.append("")

    # ---------- 3. 组合过滤 ----------
    md.append("## 3. 组合：进场更挑 + 更早离场\n")
    md.append(HEADER)
    combos = [
        ("A 基线", dict(LOOSE), 0.0, short),
        ("B A+开盘低于昨收1%", dict(LOOSE), -1.0, short),
        ("C B+振幅≤8%", dict(LOOSE, max_range=8.0), -1.0, short),
        ("D C+成交额≥3亿", dict(LOOSE, max_range=8.0, min_amount=3.0), -1.0, short),
        ("E D+5日涨幅≤12%", dict(LOOSE, max_range=8.0, min_amount=3.0, max_ret5=12.0), -1.0, short),
        ("F E+连涨≤4", dict(LOOSE, max_range=8.0, min_amount=3.0, max_ret5=12.0,
                          max_streak=4), -1.0, short),
        ("G F+ATR≤3%", dict(LOOSE, max_range=8.0, min_amount=3.0, max_ret5=12.0,
                          max_streak=4, max_atr=3.0), -1.0, short),
        ("H G 用严格选股", dict(STRICT, max_range=8.0, min_amount=3.0, max_ret5=12.0,
                            max_streak=4, max_atr=3.0), -1.0, short),
    ]
    for label, kw, gap, sell in combos:
        md.append(line(evaluate(series, kw, sell, gap, cache, label)))
    md.append("")

    # ---------- 4. 短线出场参数（用 G 的选股） ----------
    md.append("## 4. 短线出场参数（选股 = G）\n")
    md.append("| 止盈/止损/持有 | 笔数 | 训练胜率 | 训练均值 | 验证胜率 | 验证均值 |")
    md.append("| --- | --- | --- | --- | --- | --- |")
    kw_g = dict(LOOSE, max_range=8.0, min_amount=3.0, max_ret5=12.0, max_streak=4, max_atr=3.0)
    best = []
    for take in (2.0, 2.5, 3.0, 4.0, 5.0):
        for stop in (2.0, 3.0, 4.0, 6.0):
            for hold in (2, 3, 4):
                s = F.Sell(take, stop, hold, 0)
                r = evaluate(series, kw_g, s, -1.0, cache, "-")
                a, b = r["train"], r["test"]
                score = min(a["win"], b["win"]) if r["n"] >= 120 else 0
                best.append((score, b["win"], a["win"], b["avg"], r["n"], take, stop, hold))
    best.sort(reverse=True)
    for score, tw, aw, av, n, take, stop, hold in best[:10]:
        md.append(f"| {take}/{stop}/{hold} | {n} | {aw*100:.1f}% | {av*100:+.2f}% | "
                  f"{tw*100:.1f}% | — |")
    md.append("")

    # ---------- 5. 评分权重 ----------
    md.append("## 5. 评分权重（对排序准确度的影响）\n")
    md.extend(score_section(t_short))

    text = "\n".join(md)
    print(text)
    if args.md:
        OUT.parent.mkdir(parents=True, exist_ok=True)
        OUT.write_text(text, encoding="utf-8")
        print(f"wrote {OUT}")


def components(t):
    """复刻 FactorCalculator 的六个归一化因子（0..100）。"""
    trend = max(0.0, min(1.0, (t["dist20"] / 100) / 0.10)) * 100
    mom = max(0.0, min(1.0, (t["ret5"] / 100 + 0.05) / 0.15)) * 100
    vol = max(0.0, min(1.0, (t["volr5"] - 1.0) / 1.0)) * 100
    pos = max(0.0, min(1.0, 1 - abs(t["pos"] - 0.75) / 0.75)) * 100
    brk = max(0.0, min(1.0, (t["breakout"] / 100) / 0.05)) * 100
    surge = max(0.0, min(1.0, (t["volr5"] - 1.0) / 2.0)) * 100
    return dict(trend=trend, mom=mom, vol=vol, pos=pos, brk=brk, surge=surge)


def score_section(trades):
    out = []
    rows = [(t, components(t)) for t in trades]
    train = [r for r in rows if TRAIN[0] <= r[0]["day"] <= TRAIN[1]]
    test = [r for r in rows if TEST[0] <= r[0]["day"] <= TEST[1]]

    def quartile(rows_, w):
        total = sum(w.values())
        if not total or not rows_:
            return (0.0, 0.0, 0.0)
        scored = sorted(rows_, key=lambda r: -sum(w[k] * r[1][k] for k in w) / total)
        k = max(1, len(scored) // 4)
        top = [r[0]["ret"] for r in scored[:k]]
        rest = [r[0]["ret"] for r in scored[k:]]
        return (sum(1 for r in top if r > 0) / len(top),
                sum(top) / len(top),
                sum(1 for r in rest if r > 0) / len(rest))

    cur = dict(trend=0, mom=20, vol=0, pos=15, brk=30, surge=35)
    a, b = quartile(train, cur), quartile(test, cur)
    out.append(f"当前权重（动量20/位置15/突破30/爆发35）：训练前 25% 胜率 {a[0]*100:.1f}% / "
               f"均值 {a[1]*100:+.2f}%，其余 {a[2]*100:.1f}%；验证前 25% 胜率 {b[0]*100:.1f}% / "
               f"均值 {b[1]*100:+.2f}%，其余 {b[2]*100:.1f}%\n")

    random.seed(13)
    best = None
    for _ in range(600):
        w = dict(trend=random.choice([0, 5, 10]),
                 mom=random.choice([0, 10, 20, 30]),
                 vol=random.choice([0, 10, 20]),
                 pos=random.choice([0, 5, 15]),
                 brk=random.choice([0, 20, 30, 40]),
                 surge=random.choice([0, 15, 25, 35]))
        if sum(w.values()) == 0:
            continue
        q = quartile(train, w)
        if best is None or q[0] > best[0][0]:
            best = (q, w)
    _, w = best
    a, b = quartile(train, w), quartile(test, w)
    out.append(f"随机搜 600 组（按训练集前 25% 胜率选）：训练 {a[0]*100:.1f}% / {a[1]*100:+.2f}%，"
               f"其余 {a[2]*100:.1f}%；验证 {b[0]*100:.1f}% / {b[1]*100:+.2f}%，其余 {b[2]*100:.1f}%；"
               f"权重 动量{w['mom']}/位置{w['pos']}/突破{w['brk']}/爆发{w['surge']}"
               f"/趋势{w['trend']}/量能{w['vol']}\n")

    out.append("| 单因子（前 25% vs 其余，全样本） | 前 25% 胜率 | 前 25% 均值 | 其余胜率 |")
    out.append("| --- | --- | --- | --- |")
    for k in ("trend", "mom", "vol", "pos", "brk", "surge"):
        w1 = {x: 0 for x in ("trend", "mom", "vol", "pos", "brk", "surge")}
        w1[k] = 1
        q = quartile(rows, w1)
        out.append(f"| {k} | {q[0]*100:.1f}% | {q[1]*100:+.2f}% | {q[2]*100:.1f}% |")
    return out


if __name__ == "__main__":
    main()