"""M13 评分形状实验：把「突破越猛越好」改成「适度突破最好」，看排序是否真的变准。

指标：按评分取前 25%，比较训练/验证的胜率与均值；再看五分位的单调性。
"""

from __future__ import annotations

from datetime import date

import features_m13 as F

TRAIN = (date(2024, 7, 1), date(2025, 12, 31))
TEST = (date(2026, 1, 1), date(2026, 12, 4))
LOOSE = dict(lookback=60, vol=2.0, vol_cap=0.0, chg_min=3.0, chg_max=9.5,
             pos=0.0, dist_min=0.0, dist_max=0.0)


def clamp(x, lo=0.0, hi=1.0):
    return max(lo, min(hi, x))


def shaped(t, brk_peak=5.0, mom_peak=None, w=None):
    """brk_peak：突破强度得分峰值（百分数）；None 表示用旧的全量程 5%。"""
    trend = clamp((t["dist20"] / 100) / 0.10) * 100
    if mom_peak is None:
        mom = clamp((t["ret5"] / 100 + 0.05) / 0.15) * 100
    else:
        mom = clamp(1 - abs(t["ret5"] - mom_peak) / 15.0) * 100
    vol = clamp((t["volr5"] - 1.0) / 1.0) * 100
    pos = clamp(1 - abs(t["pos"] - 0.75) / 0.75) * 100
    brk = clamp(1 - abs(t["breakout"] - brk_peak) / brk_peak) * 100 if brk_peak else \
        clamp((t["breakout"] / 100) / 0.05) * 100
    surge = clamp((t["volr5"] - 1.0) / 2.0) * 100
    w = w or dict(trend=0, mom=20, vol=0, pos=15, brk=30, surge=35)
    total = sum(w.values())
    return (w["trend"] * trend + w["mom"] * mom + w["vol"] * vol + w["pos"] * pos +
            w["brk"] * brk + w["surge"] * surge) / total


def evaluate(rows, fn, name):
    out = []
    for label, window in (("训练", TRAIN), ("验证", TEST)):
        sub = [t for t in rows if window[0] <= t["day"] <= window[1]]
        ranked = sorted(sub, key=lambda t: -fn(t))
        k = max(1, len(ranked) // 4)
        top = [t["ret"] for t in ranked[:k]]
        rest = [t["ret"] for t in ranked[k:]]
        out.append(f"{label} 前25% 胜率 {sum(1 for r in top if r > 0)/len(top)*100:.1f}% / "
                   f"均值 {sum(top)/len(top)*100:+.2f}%，其余 {sum(1 for r in rest if r > 0)/len(rest)*100:.1f}%")
    print(f"| {name} | {out[0]} | {out[1]} |")


def main() -> None:
    series = F.load()
    picks = F.scan(series, F.Pick(**LOOSE), TRAIN[0], TEST[1])
    rows = F.run(series, picks, F.Sell(2.5, 3.0, 4, 0), 0.0, 0.0)
    print(f"样本 {len(rows)} 笔\n")
    print("| 方案 | 训练 | 验证 |")
    print("| --- | --- | --- |")
    evaluate(rows, lambda t: shaped(t), "V0 现行（突破5%满/动量线性）")
    evaluate(rows, lambda t: shaped(t, brk_peak=2.5), "V1 突破峰值2.5%")
    evaluate(rows, lambda t: shaped(t, brk_peak=1.5), "V2 突破峰值1.5%")
    evaluate(rows, lambda t: shaped(t, brk_peak=2.5, mom_peak=10.0), "V3 V1+动量峰值10%")
    evaluate(rows, lambda t: shaped(t, brk_peak=2.5, mom_peak=10.0,
                                    w=dict(trend=0, mom=10, vol=20, pos=20, brk=15, surge=35)),
             "V4 V3 重量能/位置")
    evaluate(rows, lambda t: shaped(t, brk_peak=2.5, mom_peak=10.0,
                                    w=dict(trend=0, mom=0, vol=20, pos=30, brk=15, surge=35)),
             "V5 V3 去动量")

    # 五分位单调性（全样本）
    print("\n五分位胜率（全样本，V3 形状）：")
    ranked = sorted(rows, key=lambda t: -shaped(t, brk_peak=2.5, mom_peak=10.0))
    n = len(ranked) // 5
    for i in range(5):
        part = ranked[i * n:(i + 1) * n]
        win = sum(1 for t in part if t["ret"] > 0) / len(part)
        avg = sum(t["ret"] for t in part) / len(part)
        print(f"第{i+1}档 胜率 {win*100:.1f}% 均值 {avg*100:+.2f}%")

    print("\n五分位胜率（全样本，V0 现行）：")
    ranked = sorted(rows, key=lambda t: -shaped(t))
    for i in range(5):
        part = ranked[i * n:(i + 1) * n]
        win = sum(1 for t in part if t["ret"] > 0) / len(part)
        avg = sum(t["ret"] for t in part) / len(part)
        print(f"第{i+1}档 胜率 {win*100:.1f}% 均值 {avg*100:+.2f}%")


if __name__ == "__main__":
    main()