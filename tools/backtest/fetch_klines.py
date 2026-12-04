"""抓取 A 股日线用于策略回测（东财 push2his，前复权）。

用法：
    python tools/backtest/fetch_klines.py --out tests/backtest/data/klines_2026.csv

输出单文件 CSV：symbol,date,open,high,low,close,volume,amount,turnover,pct
数据窗口默认 2026-06-01 ~ 2026-12-31，覆盖 11 月回测所需的 120 根前置与 12 月初出场窗口。
"""

from __future__ import annotations

import argparse
import concurrent.futures as futures
import json
import os
import sys
import time
import urllib.request

KLINE_URL = (
    "https://push2his.eastmoney.com/api/qt/stock/kline/get"
    "?secid={secid}&fields1=f1,f2,f3,f4,f5,f6"
    "&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61"
    "&klt=101&fqt=1&beg={beg}&end={end}"
)
HEADERS = {"User-Agent": "Mozilla/5.0", "Referer": "https://quote.eastmoney.com/"}


def secid(symbol: str) -> str:
    code, suffix = symbol.split(".")
    return ("1." if suffix == "SH" else "0.") + code


def load_universe(path: str) -> list[tuple[str, str]]:
    with open(path, encoding="utf-8") as fh:
        raw = json.load(fh)
    out = []
    for item in raw:
        code = item["s"]
        name = item["n"]
        # 剔除 ST / 退市 / B 股：短线策略不碰，且涨跌幅规则不同
        if "ST" in name.upper() or "退" in name:
            continue
        num = code.split(".")[0]
        if num.startswith("200") or num.startswith("900"):
            continue
        out.append((code, name))
    return out


def fetch(symbol: str, beg: str, end: str, retries: int = 3) -> tuple[str, list[str]]:
    url = KLINE_URL.format(secid=secid(symbol), beg=beg, end=end)
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(req, timeout=15) as resp:
                payload = json.loads(resp.read().decode("utf-8"))
            data = payload.get("data")
            if not data:
                return symbol, []
            return symbol, data.get("klines") or []
        except Exception:  # 网络抖动重试，仍失败就跳过该票
            time.sleep(0.5 * (attempt + 1))
    return symbol, []


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--universe", default=os.path.join(root, "app/src/main/assets/universe_seed.json"))
    parser.add_argument("--out", default=os.path.join(root, "tests/backtest/data/klines_2026.csv"))
    parser.add_argument("--beg", default="20260601")
    parser.add_argument("--end", default="20261231")
    parser.add_argument("--workers", type=int, default=16)
    parser.add_argument("--limit", type=int, default=0)
    args = parser.parse_args()

    universe = load_universe(args.universe)
    if args.limit:
        universe = universe[: args.limit]
    os.makedirs(os.path.dirname(args.out), exist_ok=True)

    rows = 0
    empty = 0
    started = time.time()
    with open(args.out, "w", encoding="utf-8", newline="") as fh:
        fh.write("symbol,date,open,high,low,close,volume,amount,turnover,pct\n")
        with futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
            tasks = [pool.submit(fetch, s, args.beg, args.end) for s, _ in universe]
            done = 0
            for task in futures.as_completed(tasks):
                symbol, klines = task.result()
                done += 1
                if not klines:
                    empty += 1
                for line in klines:
                    parts = line.split(",")
                    if len(parts) < 11:
                        continue
                    fh.write(f"{symbol},{parts[0]},{parts[1]},{parts[3]},{parts[4]},{parts[2]},"
                             f"{parts[5]},{parts[6]},{parts[10]},{parts[8]}\n")
                    rows += 1
                if done % 500 == 0:
                    print(f"{done}/{len(universe)} 只，{rows} 行，{time.time() - started:.0f}s", flush=True)
    print(f"完成：{len(universe)} 只（空 {empty}），{rows} 行 → {args.out}，耗时 {time.time() - started:.0f}s")
    return 0


if __name__ == "__main__":
    sys.exit(main())