"""M13 质量评分实验：用「连涨少、振幅小、成交额够、量能温和、位置不极端」重造评分，
要求训练与验证两段都比「按旧评分取前 25%」更准。"""

from __future__ import annotations

import math
import random
from datetime import date

import features_m13 as F

TRAIN = (date(2024, 7, 1), date(2025, 12, 31))
TEST = (date(2026, 1, 1), date(2026, 12, 4))
LOOSE = dict(lookback=60, vol=2.0, vol_cap=0.0, chg_min=3.0, chg_max=9.5,
             pos=0.0, dist_min=0.0, dist_max=0.0)


def clamp(x, lo=0.0, hi=1.0):
    return max(lo, min(hi, x))


def quality(t):
    """每个因子先转成 0..1 的「越好越高」，与旧评分的关键差别是方向。"""
    return dict(
        streak=clamp((4.5 - t["streak"]) / 3.5),
        rng=clamp((11.0 - t["range_pct"]) / 7.0),
        amt=clamp(math.log10(max(t["amount_yi"], 0.1)) / 1.0),
        volr=clamp((t["volr5"] - 1.0) / 0.8),
        pos=clamp(1 - abs(t["pos"] - 0.72) / 0.40),
        dist=clamp((14.0 - t["dist20"]) / 8.0),
        brk=clamp(1 - abs(t["breakout"] - 2.0) / 2.0),
        mom=clamp(1 - abs(t["ret5"] - 10.0) / 12.0),
    )


def evaluate(rows, weights, name):
    total = sum(weights.values())
    out = []
    for label, window in (("训练", TRAIN), ("验证", TEST)):
        sub = [t for t in rows if window[0] <= t["day"] <= window[1]]
        scored = sorted(sub, key=lambda t: -sum(weights[k] * quality(t)[k] for k in weights) / total)
        k = max(1, len(scored) // 4)
        top = [t["ret"] for t in scored[:k]]
        rest = [t["ret"] for t in scored[k:]]
        out.append((sum(1 for r in top if r > 0) / len(top),
                    sum(top) / len(top),
                    sum(1 for r in rest if r > 0) / len(rest)))
    print(f"| {name} | {out[0][0]*100:.1f}% / {out[0][1]*100:+.2f}% | 其余 {out[0][2]*100:.1f}% | "
          f"{out[1][0]*100:.1f}% / {out[1][1]*100:+.2f}% | 其余 {out[1][2]*100:.1f}% |")
    return out


def main() -> None:
    series = F.load()
    picks = F.scan(series, F.Pick(**LOOSE), TRAIN[0], TEST[1])
    rows = F.run(series, picks, F.Sell(2.5, 3.0, 4, 0), 0.0, 0.0)
    print(f"样本 {len(rows)} 笔（短线 2.5/3/4）\n")
    print("| 权重方案 | 训练 前25% 胜率/均值 | 训练其余 | 验证 前25% 胜率/均值 | 验证其余 |")
    print("| --- | --- | --- | --- | --- |")
    base = dict(streak=0, rng=0, amt=0, volr=0, pos=0, dist=0, brk=30, mom=20)
    evaluate(rows, base, "旧口径等价（突破30/动量20，正向）")
    cands = {
        "连涨+振幅": dict(streak=50, rng=50, amt=0, volr=0, pos=0, dist=0, brk=0, mom=0),
        "连涨+振幅+成交额": dict(streak=40, rng=30, amt=30, volr=0, pos=0, dist=0, brk=0, mom=0),
        "四因子等权": dict(streak=25, rng=25, amt=25, volr=25, pos=0, dist=0, brk=0, mom=0),
        "四因子+位置": dict(streak=20, rng=20, amt=20, volr=20, pos=20, dist=0, brk=0, mom=0),
        "全因子": dict(streak=15, rng=15, amt=15, volr=15, pos=15, dist=15, brk=5, mom=5),
    }
    for name, w in cands.items():
        evaluate(rows, w, name)

    random.seed(7)
    best = None
    for _ in range(800):
        w = {k: random.choice([0, 5, 10, 20, 30]) for k in
             ("streak", "rng", "amt", "volr", "pos", "dist", "brk", "mom")}
        if sum(w.values()) == 0:
            continue
        total = sum(w.values())
        tr = [t for t in rows if TRAIN[0] <= t["day"] <= TRAIN[1]]
        scored = sorted(tr, key=lambda t: -sum(w[k] * quality(t)[k] for k in w) / total)
        k = max(1, len(scored) // 4)
        top = [t["ret"] for t in scored[:k]]
        win = sum(1 for r in top if r > 0) / len(top)
        if best is None or win > best[0]:
            best = (win, w)
    print("\n训练集最优权重（800 组随机）：", best[1])
    evaluate(rows, best[1], "训练最优")


if __name__ == "__main__":
    main()