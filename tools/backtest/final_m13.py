"""M13 决赛：给候选配置算全窗指标（含 ≥5% 占比、平均持有、出场分布），据此定出厂参数。"""

from __future__ import annotations

from datetime import date

import features_m13 as F

TRAIN = (date(2024, 7, 1), date(2025, 12, 31))
TEST = (date(2026, 1, 1), date(2026, 12, 4))
BASE = dict(lookback=60, vol=3.0, vol_cap=6.0, chg_min=3.0, chg_max=7.0,
            pos=0.5, dist_min=6.0, dist_max=15.0)


def report(trades, label):
    if not trades:
        print(f"{label}: 0 笔")
        return
    r = [t["ret"] for t in trades]
    hit5 = sum(1 for x in r if x >= 0.05) / len(r)
    win = sum(1 for x in r if x > 0) / len(r)
    print(f"{label}: {len(r)} 笔 | ≥5% {hit5*100:.1f}% | 胜率 {win*100:.1f}% | "
          f"均值 {sum(r)/len(r)*100:+.2f}% | 持有 {sum(t['off'] for t in trades)/len(trades):.1f}")


def main() -> None:
    series = F.load()
    configs = [
        ("中线 S0 无低开", dict(BASE), -0.0, F.Sell(5.5, 6.0, 30, 0)),
        ("中线 S0 低开1%", dict(BASE), -1.0, F.Sell(5.5, 6.0, 30, 0)),
        ("中线 S1 连涨4 低开1%", dict(BASE, max_streak=4), -1.0, F.Sell(5.5, 6.0, 30, 0)),
        ("中线 S6 连涨4+振幅8", dict(BASE, max_streak=4, max_range=8.0), 0.0, F.Sell(5.5, 6.0, 30, 0)),
        ("中线 S6 连涨4+振幅8 低开1%", dict(BASE, max_streak=4, max_range=8.0), -1.0,
         F.Sell(5.5, 6.0, 30, 0)),
        ("短线 S0 低开1% 2.5/3/4", dict(BASE), -1.0, F.Sell(2.5, 3.0, 4, 0)),
        ("短线 S1 连涨4 低开1% 2.5/3/4", dict(BASE, max_streak=4), -1.0, F.Sell(2.5, 3.0, 4, 0)),
        ("短线 S6 连涨4+振幅8 无低开 2.5/3/4", dict(BASE, max_streak=4, max_range=8.0), 0.0,
         F.Sell(2.5, 3.0, 4, 0)),
        ("短线 S6 连涨4+振幅8 低开1% 2.5/3/4", dict(BASE, max_streak=4, max_range=8.0), -1.0,
         F.Sell(2.5, 3.0, 4, 0)),
        ("短线 S6 低开1% 3/2.5/4", dict(BASE, max_streak=4, max_range=8.0), -1.0,
         F.Sell(3.0, 2.5, 4, 0)),
        ("短线 S6 低开1% 5.5/4/4", dict(BASE, max_streak=4, max_range=8.0), -1.0,
         F.Sell(5.5, 4.0, 4, 0)),
    ]
    for name, kw, gap, sell in configs:
        picks = F.scan(series, F.Pick(**kw), TRAIN[0], TEST[1])
        tr = F.run(series, picks, sell, 0.0, gap)
        tr_train = [t for t in tr if TRAIN[0] <= t["day"] <= TRAIN[1]]
        tr_test = [t for t in tr if TEST[0] <= t["day"] <= TEST[1]]
        report(tr, f"全窗 {name}")
        report(tr_train, "      训练")
        report(tr_test, "      验证")
        reasons = {}
        for t in tr:
            reasons[t["reason"]] = reasons.get(t["reason"], 0) + 1
        print("      出场", reasons)


if __name__ == "__main__":
    main()