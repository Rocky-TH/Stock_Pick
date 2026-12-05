"""M12 策略家族搜索：突破 / 回踩 / 超跌反弹三类信号，在 6~12 月真实日线上比期望。

做法：先用 numpy 把每只票的特征算一遍，再随机采样参数组合做筛选，
最后对排名靠前的组合做「分月稳定性」检查，避免只挑到某一段的运气。

用法：
    python tools/backtest/search_m12.py
输出：
    tests/backtest/out/m12_search.md
"""

from __future__ import annotations

import argparse
import csv
import random
from collections import defaultdict
from datetime import date
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "tests" / "backtest" / "data" / "klines_2026.csv"
OUT = ROOT / "tests" / "backtest" / "out" / "m12_search.md"
CSV_PATH = DATA
COST = 0.0025
MIN_BARS = 62


class Stock:
    def __init__(self, code: str, rows: list[list[str]]):
        self.code = code
        self.dates = np.array([date.fromisoformat(r[0]) for r in rows])
        o, h, l, c, v = (np.array([float(r[i]) for r in rows]) for i in range(1, 6))
        self.o, self.h, self.l, self.c, self.v = o, h, l, c, v
        self.ma5 = _roll(c, 5)
        self.ma10 = _roll(c, 10)
        self.ma20 = _roll(c, 20)
        self.ma60 = _roll(c, 60)
        self.avgvol20 = _roll(v, 20)
        self.chg = np.concatenate([[0.0], np.divide(c[1:], c[:-1], out=np.ones(len(c) - 1),
                                                    where=c[:-1] > 0) - 1.0]) * 100
        rng = np.where(h - l > 0, h - l, np.nan)
        self.pos = np.nan_to_num((c - l) / rng, nan=0.5)
        self.dist20 = np.divide(c, self.ma20, out=np.ones_like(c), where=self.ma20 > 0) - 1.0
        self.dist60 = np.divide(c, self.ma60, out=np.ones_like(c), where=self.ma60 > 0) - 1.0
        self.ret3 = _ret(c, 3)
        self.ret5 = _ret(c, 5)
        self.ret20 = _ret(c, 20)
        self.prior = {n: _prior_high(h, n) for n in (10, 15, 20, 30, 60)}
        self.limit = 0.20 if code[:3] in ("300", "301", "688") else 0.10


def _roll(x: np.ndarray, n: int) -> np.ndarray:
    out = np.full(len(x), np.nan)
    if len(x) >= n:
        cs = np.cumsum(np.insert(x, 0, 0.0))
        out[n - 1:] = (cs[n:] - cs[:-n]) / n
    return out


def _ret(c: np.ndarray, n: int) -> np.ndarray:
    out = np.full(len(c), np.nan)
    if len(c) > n:
        out[n:] = c[n:] / c[:-n] - 1.0
    return out


def _prior_high(h: np.ndarray, n: int) -> np.ndarray:
    out = np.full(len(h), np.nan)
    for i in range(n, len(h)):
        out[i] = h[i - n:i].max()
    return out


def load() -> list[Stock]:
    grouped: dict[str, list[list[str]]] = defaultdict(list)
    with CSV_PATH.open(encoding="utf-8") as fh:
        for row in csv.reader(fh):
            if not row or row[0] == "symbol" or len(row) < 7:
                continue
            grouped[row[0]].append([row[1], row[2], row[3], row[4], row[5], row[6]])
    return [Stock(code, rows) for code, rows in grouped.items() if len(rows) > MIN_BARS + 2]


class Params:
    __slots__ = ("family", "lookback", "vol", "vol_cap", "chg_min", "chg_max", "pos",
                 "d20_min", "d20_max", "d60_min", "ret3_max", "gap")

    def __init__(self, **kw):
        for k in self.__slots__:
            setattr(self, k, kw.get(k))
        self.family = kw["family"]

    def key(self) -> str:
        if self.family == "breakout":
            return (f"突破{self.lookback}日/量{self.vol}-{self.vol_cap}倍/涨幅{self.chg_min}~{self.chg_max}%/"
                    f"分位{self.pos}/距MA20 {self.d20_min}~{self.d20_max}%/追高≤{self.gap}%")
        if self.family == "pullback":
            return f"回踩MA20/距MA20≤{self.d20_max}%/分位≥{self.pos}/量≥{self.vol}倍/追高≤{self.gap}%"
        return f"超跌3日≤{self.ret3_max}%/站MA60/分位≥{self.pos}/量≥{self.vol}倍/追高≤{self.gap}%"


def signal_indexes(s: Stock, p: Params, start: date, end: date) -> list[int]:
    n = len(s.c)
    valid = np.zeros(n, dtype=bool)
    valid[MIN_BARS:n - 1] = True
    valid &= (s.dates >= np.datetime64(start)) & (s.dates <= np.datetime64(end))
    if p.family == "breakout":
        ph = s.prior[p.lookback]
        cond = (s.c > ph * 1.005) & (s.ma5 > s.ma20)
        cond &= (s.chg >= p.chg_min) & (s.chg <= p.chg_max) & (s.pos >= p.pos)
        cond &= (s.v >= s.avgvol20 * p.vol) & (s.v <= s.avgvol20 * p.vol_cap)
        cond &= (s.dist20 >= p.d20_min / 100) & (s.dist20 <= p.d20_max / 100)
        cond &= s.dist60 >= p.d60_min / 100
    elif p.family == "pullback":
        cond = (s.ma20 > s.ma60) & (s.l <= s.ma20 * 1.005) & (s.c > s.ma20)
        cond &= (s.dist20 <= p.d20_max / 100) & (s.chg > -3.0) & (s.pos >= p.pos)
        cond &= (s.v >= s.avgvol20 * p.vol)
    else:
        cond = (s.ret3 <= p.ret3_max / 100) & (s.c > s.ma60) & (s.pos >= p.pos)
        cond &= (s.chg > 0) & (s.v >= s.avgvol20 * p.vol)
    cond &= valid
    return list(np.flatnonzero(cond))


def simulate(s: Stock, i: int, take: float, stop: float, hold: int, break_ma: int,
             gap: float) -> tuple[float, int] | None:
    sig_close = s.c[i]
    entry = s.o[i + 1]
    if entry <= 0:
        return None
    if entry >= sig_close * (1 + gap / 100):
        return None
    if entry >= sig_close * (1 + s.limit * 0.95):
        return None
    take_p = entry * (1 + take / 100)
    stop_p = entry * (1 - stop / 100)
    for offset in range(hold + 1):
        j = i + 1 + offset
        if j >= len(s.c):
            break
        if s.l[j] <= stop_p:
            return stop_p / entry - 1 - COST, offset
        if s.h[j] >= take_p:
            return take_p / entry - 1 - COST, offset
        if break_ma > 0 and offset > 0:
            m = s.ma5[j] if break_ma == 5 else s.ma10[j]
            if not np.isnan(m) and s.c[j] < m:
                return s.c[j] / entry - 1 - COST, offset
        if offset == hold:
            return s.c[j] / entry - 1 - COST, offset
    return s.c[-1] / entry - 1 - COST, hold


def evaluate(stocks, p: Params, start: date, end: date, take=5.5, stop=3.0, hold=10,
             break_ma=0, max_per_day=0) -> dict:
    trades = []
    for s in stocks:
        for i in signal_indexes(s, p, start, end):
            r = simulate(s, i, take, stop, hold, break_ma, p.gap)
            if r:
                trades.append((s.dates[i], r[0], r[1]))
    return summarize(trades)


def summarize(trades) -> dict:
    if not trades:
        return dict(n=0, hit5=0.0, win=0.0, avg=0.0, days=0.0)
    rets = np.array([t[1] for t in trades])
    return dict(n=len(rets), hit5=float((rets >= 0.05).mean()), win=float((rets > 0).mean()),
                avg=float(rets.mean()), days=float(np.mean([t[2] for t in trades])))


def sample(rng: random.Random) -> Params:
    family = rng.choice(["breakout", "breakout", "pullback", "oversold"])
    gap = rng.choice([0.0, 0.5, 1.0, 2.0, 5.0])
    if family == "breakout":
        return Params(family=family, lookback=rng.choice([10, 15, 20, 30, 60]),
                      vol=rng.choice([1.2, 1.5, 2.0, 2.5, 3.0]),
                      vol_cap=rng.choice([3.0, 4.0, 6.0, 99.0]),
                      chg_min=rng.choice([-2.0, 0.0, 2.0, 3.0]),
                      chg_max=rng.choice([5.0, 7.0, 9.5]),
                      pos=rng.choice([0.0, 0.5, 0.7, 0.85]),
                      d20_min=rng.choice([-99.0, 0.0, 3.0, 6.0]),
                      d20_max=rng.choice([8.0, 15.0, 99.0]),
                      d60_min=rng.choice([-99.0, 0.0]),
                      ret3_max=-99.0, gap=gap)
    if family == "pullback":
        return Params(family=family, lookback=0, vol=rng.choice([0.8, 1.0, 1.3]),
                      vol_cap=99.0, chg_min=-99.0, chg_max=99.0,
                      pos=rng.choice([0.3, 0.5, 0.7]),
                      d20_min=-99.0, d20_max=rng.choice([0.0, 2.0, 5.0]),
                      d60_min=-99.0, ret3_max=-99.0, gap=gap)
    return Params(family=family, lookback=0, vol=rng.choice([1.0, 1.3, 1.6]),
                  vol_cap=99.0, chg_min=-99.0, chg_max=99.0,
                  pos=rng.choice([0.5, 0.6, 0.75]),
                  d20_min=-99.0, d20_max=99.0, d60_min=-99.0,
                  ret3_max=rng.choice([-5.0, -7.0, -9.0, -12.0]), gap=gap)


def row(md: list[str], label: str, s: dict) -> None:
    md.append(f"| {label} | {s['n']} | {s['hit5']*100:.1f}% | {s['win']*100:.1f}% | "
              f"{s['avg']*100:+.2f}% | {s['days']:.1f} |")


def main() -> None:
    global CSV_PATH, OUT
    ap = argparse.ArgumentParser()
    ap.add_argument("--csv", default=str(DATA))
    ap.add_argument("--start", default="2026-06-01")
    ap.add_argument("--end", default="2026-12-04")
    ap.add_argument("--out", default=str(OUT))
    ap.add_argument("--iters", type=int, default=1500)
    ap.add_argument("--min-trades", type=int, default=40)
    args = ap.parse_args()
    CSV_PATH = Path(args.csv)
    OUT = Path(args.out)
    stocks = load()
    start = date.fromisoformat(args.start)
    end = date.fromisoformat(args.end)
    rng = random.Random(20261205)
    results = []
    seen = set()
    for _ in range(args.iters):
        p = sample(rng)
        k = p.key()
        if k in seen:
            continue
        seen.add(k)
        s = evaluate(stocks, p, start, end)
        if s["n"] >= args.min_trades:
            results.append((p, s))
    md = [f"# M12 参数搜索（{start} ~ {end}，{len(stocks)} 只，笔数≥{args.min_trades}）\n",
          f"共评估 {len(seen)} 组，满足笔数门槛 {len(results)} 组。\n"]
    md.append("## 按平均收益排序（前 15）\n")
    md.append("| 方案 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |\n| --- | --- | --- | --- | --- | --- |")
    for p, s in sorted(results, key=lambda x: -x[1]["avg"])[:15]:
        row(md, p.key(), s)
    md.append("\n## 按 ≥5% 占比排序（前 15）\n")
    md.append("| 方案 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 | 平均持有 |\n| --- | --- | --- | --- | --- | --- |")
    for p, s in sorted(results, key=lambda x: -x[1]["hit5"])[:15]:
        row(md, p.key(), s)

    md.append("\n## 前 5（按平均收益）的分月稳定性\n")
    md.append("| 方案 | 月份 | 笔数 | ≥5% 占比 | 胜率 | 平均收益 |\n| --- | --- | --- | --- | --- | --- |")
    months = []
    cursor = date(start.year, start.month, 1)
    while cursor <= end:
        nxt = date(cursor.year + (cursor.month // 12), cursor.month % 12 + 1, 1)
        months.append((cursor.strftime("%Y-%m"), max(cursor, start), min(date.fromordinal(nxt.toordinal() - 1), end)))
        cursor = nxt
    for p, _ in sorted(results, key=lambda x: -x[1]["avg"])[:5]:
        for name, ms, me in months:
            s = evaluate(stocks, p, ms, me)
            md.append(f"| {p.key()[:38]} | {name} | {s['n']} | {s['hit5']*100:.0f}% | "
                      f"{s['win']*100:.0f}% | {s['avg']*100:+.2f}% |")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(md) + "\n", encoding="utf-8")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()