"""抓取回测用日线（腾讯 qfq 前复权），并按成交额榜单限定样本。

东财 kline 在执行时被限流（连接被重置），改用 App 已在用的腾讯 `fqkline` 接口；
成交额腾讯不返回，用 `收盘价 × 成交量 × 100` 近似（仅用于流动性排序与展示）。

用法：
    python tools/backtest/fetch_tencent.py --top 1000
"""

from __future__ import annotations

import argparse
import concurrent.futures as futures
import json
import os
import sys
import time
import urllib.request

KLINE = ("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get"
         "?param={sym},day,{beg},{end},{bars},qfq")
CLIST = ("https://push2.eastmoney.com/api/qt/clist/get?"
         "pn={pn}&pz=100&po=1&np=1&fltt=2&invt=2&fid=f6"
         "&fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23&fields=f12,f13,f14,f6")
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
    "Referer": "https://quote.eastmoney.com/center/gridlist.html",
}


def http_json(url: str, timeout: int = 15, retries: int = 4):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except Exception as err:  # 榜单接口偶发断连，退避重试
            last = err
            time.sleep(1.0 + attempt)
    raise last


def ranking(top: int) -> list[str]:
    """东财榜单（被限流时由调用方回退到种子抽样）。"""
    out: list[str] = []
    page = 1
    while len(out) < top:
        data = http_json(CLIST.format(pn=page))
        diff = (data.get("data") or {}).get("diff") or []
        if not diff:
            break
        for item in diff:
            code, market, name = item["f12"], item["f13"], item["f14"]
            if "ST" in name.upper() or "退" in name:
                continue
            if code.startswith(("200", "900")):
                continue
            out.append(("sh" if str(market) == "1" else "sz") + code)
        page += 1
        if page > 60:
            break
    return out[:top]


def from_seed(every: int) -> list[str]:
    """按种子清单等距抽样：不做任何收益/流动性筛选，避免样本选择偏差。"""
    here = os.path.dirname(os.path.abspath(__file__))
    seed = os.path.join(os.path.abspath(os.path.join(here, "..", "..")),
                        "app/src/main/assets/universe_seed.json")
    with open(seed, encoding="utf-8") as fh:
        raw = json.load(fh)
    out: list[str] = []
    for idx, item in enumerate(raw):
        code, name = item["s"], item["n"]
        if "ST" in name.upper() or "退" in name:
            continue
        if code.split(".")[0].startswith(("200", "900")):
            continue
        if idx % every:
            continue
        pre, suffix = code.split(".")
        out.append(("sh" if suffix == "SH" else "sz") + pre)
    return out


def to_symbol(sym: str) -> str:
    return f"{sym[2:]}.{'SH' if sym.startswith('sh') else 'SZ'}"


def fetch(sym: str, beg: str, end: str, bars: int = 320, retries: int = 3) -> tuple[str, list[list[str]]]:
    url = KLINE.format(sym=sym, beg=beg, end=end, bars=bars)
    for attempt in range(retries):
        try:
            data = http_json(url)
            node = (data.get("data") or {}).get(sym) or {}
            return sym, (node.get("qfqday") or node.get("day") or [])
        except Exception:
            time.sleep(1.0 + attempt)
    return sym, []


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--top", type=int, default=1000)
    parser.add_argument("--seed-every", type=int, default=0,
                        help=">0 时改为对种子清单等距抽样（榜单被限流时的回退）")
    parser.add_argument("--beg", default="2026-06-01")
    parser.add_argument("--end", default="2026-12-31")
    parser.add_argument("--bars", type=int, default=320, help="每只取多少根日线（腾讯上限 640）")
    parser.add_argument("--reuse", default="", help="从已有 CSV 复用股票清单，避免重新抓榜单")
    parser.add_argument("--workers", type=int, default=6)
    parser.add_argument("--out", default=os.path.join(root, "tests/backtest/data/klines_2026.csv"))
    args = parser.parse_args()

    if args.reuse:
        import csv as _csv
        with open(args.reuse, encoding="utf-8") as fh:
            symbols = sorted({r["symbol"] for r in _csv.DictReader(fh)})
        symbols = [("sh" if s.endswith(".SH") else "sz") + s.split(".")[0] for s in symbols]
    else:
        symbols = from_seed(args.seed_every) if args.seed_every > 0 else ranking(args.top)
    print(f"样本 {len(symbols)} 只", flush=True)
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    rows = 0
    empty = 0
    t0 = time.time()
    with open(args.out, "w", encoding="utf-8", newline="") as fh:
        fh.write("symbol,date,open,high,low,close,volume,amount,turnover,pct\n")
        prev_close: dict[str, float] = {}
        with futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
            tasks = {pool.submit(fetch, s, args.beg, args.end, args.bars): s for s in symbols}
            done = 0
            for task in futures.as_completed(tasks):
                sym, klines = task.result()
                done += 1
                if not klines:
                    empty += 1
                symbol = to_symbol(sym)
                prev = 0.0
                for k in klines:
                    if len(k) < 6:
                        continue
                    date, o, c, h, low, vol = k[0], k[1], k[2], k[3], k[4], k[5]
                    try:
                        o, c, h, low, vol = float(o), float(c), float(h), float(low), float(vol)
                    except ValueError:
                        continue
                    if c <= 0:
                        continue
                    pct = (c / prev - 1.0) * 100.0 if prev > 0 else 0.0
                    amount = c * vol * 100.0
                    fh.write(f"{symbol},{date},{o},{h},{low},{c},{vol},{amount:.0f},0,{pct:.2f}\n")
                    prev = c
                    rows += 1
                prev_close[symbol] = prev
                if done % 200 == 0:
                    print(f"{done}/{len(symbols)} 只，{rows} 行，{time.time() - t0:.0f}s", flush=True)
    print(f"完成：{len(symbols)} 只（空 {empty}），{rows} 行 → {args.out}，{time.time() - t0:.0f}s")
    return 0


if __name__ == "__main__":
    sys.exit(main())
