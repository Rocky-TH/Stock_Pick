"""补齐剩余 A 股日线（腾讯 qfqday + 新浪快照估算换手率）。

东财 kline 抓了约 900 只后被整段断连（`push2his` 直接 reset），改用腾讯 `fqkline`。
腾讯不返回换手率和成交额，这里用新浪 `hs_a` 快照里的流通市值 `nmc`（万元）与现价反推
流通股本，再按 `成交量(手)×100 ÷ 流通股本` 估算换手率；成交额按 `收盘×成交量×100` 估算。
两个估算都只用于「换手率区间/成交额下限」这类粗筛，误差不影响 OHLC 与收益统计。

用法：
    python tools/backtest/fetch_tencent_all.py --skip-file tests/backtest/data/klines_all_a.csv
"""

from __future__ import annotations

import argparse
import concurrent.futures as futures
import csv
import json
import os
import time
import urllib.request

LIST = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
        "Market_Center.getHQNodeData?page={pn}&num=100&sort=symbol&asc=1&node=hs_a&_s_r_a=page")
KLINE = ("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get"
         "?param={sym},day,{beg},{end},{bars},qfq")
HEADERS = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"}


def http_json(url: str, timeout: int = 20, retries: int = 5):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return json.loads(resp.read().decode("utf-8", "replace"))
        except Exception as err:
            last = err
            time.sleep(1.0 + attempt * 1.5)
    raise last


def universe() -> list[dict]:
    """全市场快照：symbol/name/流通市值(万元)/现价，用于估算流通股本。"""
    out: dict[str, dict] = {}
    page = 1
    while page <= 80:
        data = http_json(LIST.format(pn=page))
        if not isinstance(data, list) or not data:
            break
        for item in data:
            sym = str(item.get("symbol") or "")
            name = str(item.get("name") or "")
            if "ST" in name.upper() or "退" in name:
                continue
            if not (sym.startswith("sh") or sym.startswith("sz")):
                continue
            code = sym[2:]
            if code.startswith(("200", "900")):
                continue
            try:
                nmc = float(item.get("nmc") or 0.0)  # 流通市值，万元
                trade = float(item.get("trade") or 0.0)
            except (TypeError, ValueError):
                nmc, trade = 0.0, 0.0
            suffix = "SH" if sym.startswith("sh") else "SZ"
            out.setdefault(f"{code}.{suffix}", {"symbol": f"{code}.{suffix}", "name": name,
                                               "sina": sym, "nmc": nmc, "trade": trade})
        page += 1
        time.sleep(0.4)
    return list(out.values())


def bars(sym: str, beg: str, end: str, count: int) -> list[list[str]]:
    data = http_json(KLINE.format(sym=sym, beg=beg, end=end, bars=count))
    node = (data.get("data") or {}).get(sym) or {}
    return node.get("qfqday") or node.get("day") or []


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--beg", default="2026-03-01")
    parser.add_argument("--end", default="2026-12-31")
    parser.add_argument("--bars", type=int, default=320)
    parser.add_argument("--workers", type=int, default=6)
    parser.add_argument("--skip-file", default=os.path.join(root, "tests/backtest/data/klines_all_a.csv"))
    parser.add_argument("--out", default=os.path.join(root, "tests/backtest/data/klines_all_a_part2.csv"))
    args = parser.parse_args()

    done_syms: set[str] = set()
    if os.path.exists(args.skip_file):
        with open(args.skip_file, encoding="utf-8") as fh:
            for row in csv.DictReader(fh):
                done_syms.add(row["symbol"])
    print(f"已有 {len(done_syms)} 只，跳过", flush=True)

    items = universe()
    todo = [it for it in items if it["symbol"] not in done_syms]
    print(f"universe {len(items)} 只，待补 {len(todo)} 只", flush=True)

    t0 = time.time()
    rows = 0
    empty: list[str] = []
    with open(args.out, "w", encoding="utf-8", newline="") as fh:
        fh.write("symbol,date,open,high,low,close,volume,amount,turnover,pct\n")
        with futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
            tasks = {pool.submit(bars, it["sina"], args.beg, args.end, args.bars): it for it in todo}
            done = 0
            for task in futures.as_completed(tasks):
                it = tasks[task]
                done += 1
                try:
                    klines = task.result()
                except Exception:
                    klines = []
                if not klines:
                    empty.append(it["symbol"])
                nmc = it["nmc"] * 1e4
                price = it["trade"]
                float_shares = nmc / price if price > 0 else 0.0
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
                    shares = vol * 100.0
                    turnover = shares / float_shares * 100.0 if float_shares > 0 else 0.0
                    amount = c * shares
                    fh.write(f"{it['symbol']},{date},{o},{h},{low},{c},{vol:.0f},{amount:.0f},"
                             f"{turnover:.2f},{pct:.2f}\n")
                    prev = c
                    rows += 1
                if done % 300 == 0:
                    print(f"{done}/{len(todo)} 只，{rows} 行，{time.time() - t0:.0f}s", flush=True)
    print(f"完成：{len(todo)} 只（空 {len(empty)}），{rows} 行 → {args.out}，{time.time() - t0:.0f}s")
    if empty:
        print("空样本示例：" + ",".join(empty[:10]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
