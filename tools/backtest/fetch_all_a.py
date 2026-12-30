"""抓取全部沪深 A 股日线（东财 kline，前复权，含换手率），用于全样本回测。

与 `fetch_tencent.py` 的差别：
- 样本不按成交额取前 N，而是把沪深主板 / 创业板 / 科创板全部拉下来（ST、退市、B 股、北交所排除）；
- 换手率取东财 f61（腾讯 qfqday 不返回换手率，之前那批 CSV 的 turnover 列全是 0）。

清单来源：东财 clist 连续抓取后会被断连，改用新浪 hs_a 节点；
日线来源：东财 kline（push2his），只有它返回换手率 f61。

用法：
    python tools/backtest/fetch_all_a.py --beg 20260301 --end 20261231
"""

from __future__ import annotations

import argparse
import concurrent.futures as futures
import json
import os
import time
import urllib.request

LIST = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
        "Market_Center.getHQNodeData?page={pn}&num=100&sort=symbol&asc=1&node=hs_a&_s_r_a=page")
KLINE = ("https://push2his.eastmoney.com/api/qt/stock/kline/get?secid={secid}"
         "&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61"
         "&klt=101&fqt=1&beg={beg}&end={end}")
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36",
    "Referer": "https://quote.eastmoney.com/",
}


def http_json(url: str, timeout: int = 20, retries: int = 5):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return json.loads(resp.read().decode("utf-8", "replace"))
        except Exception as err:  # 榜单/日线偶发断连，退避重试
            last = err
            time.sleep(1.0 + attempt * 1.5)
    raise last


def universe() -> list[tuple[str, str, str]]:
    """(symbol, name, secid)：新浪 hs_a 节点翻页，全市场按代码排序。"""
    out: dict[str, tuple[str, str, str]] = {}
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
            suffix = "SH" if sym.startswith("sh") else "SZ"
            market = "1" if sym.startswith("sh") else "0"
            out.setdefault(f"{code}.{suffix}", (f"{code}.{suffix}", name, f"{market}.{code}"))
        page += 1
        time.sleep(0.4)
    return list(out.values())


def bars(secid: str, beg: str, end: str):
    data = http_json(KLINE.format(secid=secid, beg=beg, end=end))
    return ((data.get("data") or {}).get("klines")) or []


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    parser = argparse.ArgumentParser()
    parser.add_argument("--beg", default="20260301")
    parser.add_argument("--end", default="20261231")
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--out", default=os.path.join(root, "tests/backtest/data/klines_all_a.csv"))
    args = parser.parse_args()

    symbols = universe()
    print(f"universe {len(symbols)} 只", flush=True)
    with open(os.path.join(os.path.dirname(args.out), "universe_all_a.csv"), "w",
              encoding="utf-8", newline="") as fh:
        fh.write("symbol,name\n")
        for sym, name, _ in symbols:
            fh.write(f"{sym},{name}\n")

    t0 = time.time()
    rows = 0
    empty: list[str] = []
    out_fh = open(args.out, "w", encoding="utf-8", newline="")
    out_fh.write("symbol,date,open,high,low,close,volume,amount,turnover,pct\n")
    with futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
        tasks = {pool.submit(bars, secid, args.beg, args.end): sym for sym, _, secid in symbols}
        done = 0
        for task in futures.as_completed(tasks):
            sym = tasks[task]
            done += 1
            try:
                klines = task.result()
            except Exception:
                klines = []
            if not klines:
                empty.append(sym)
            for k in klines:
                cells = k.split(",")
                if len(cells) < 11:
                    continue
                date, o, c, h, low, vol, amount, _amp, pct, _chg, turnover = cells[:11]
                try:
                    o, c, h, low, vol = float(o), float(c), float(h), float(low), float(vol)
                    amount, pct, turnover = float(amount), float(pct), float(turnover)
                except ValueError:
                    continue
                if c <= 0:
                    continue
                out_fh.write(f"{sym},{date},{o},{h},{low},{c},{vol:.0f},{amount:.0f},"
                             f"{turnover:.2f},{pct:.2f}\n")
                rows += 1
            if done % 300 == 0:
                print(f"{done}/{len(symbols)} 只，{rows} 行，{time.time() - t0:.0f}s", flush=True)
    out_fh.close()
    print(f"完成：{len(symbols)} 只（空 {len(empty)}），{rows} 行 → {args.out}，{time.time() - t0:.0f}s")
    if empty:
        print("空样本示例：" + ",".join(empty[:10]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
