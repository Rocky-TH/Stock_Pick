"""抓取成交额榜前 N 只（沪深主板 + 创业板 + 科创板），产出符号清单。

东财 clist 对缺少 Referer 的请求会直接断连，这里统一带上浏览器头并逐页退避重试。
"""

from __future__ import annotations

import os
import sys
import time
import urllib.request
import json

URL = ("https://push2.eastmoney.com/api/qt/clist/get?pn={pn}&pz=100&po=1&np=1&fltt=2&invt=2"
       "&fid=f6&fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23&fields=f12,f13,f14,f6")
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36",
    "Referer": "https://quote.eastmoney.com/center/gridlist.html",
    "Accept": "*/*",
}


def get(url: str):
    req = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    out = os.path.join(root, "tests/backtest/data/universe_top.txt")
    target = int(sys.argv[1]) if len(sys.argv) > 1 else 1200
    symbols: list[str] = []
    page = 1
    while len(symbols) < target and page <= 70:
        data = None
        for attempt in range(4):
            try:
                data = get(URL.format(pn=page))
                break
            except Exception as err:
                print(f"page {page} retry {attempt + 1}: {type(err).__name__}", flush=True)
                time.sleep(2.0 + attempt * 2)
        if not data or not data.get("data") or not data["data"].get("diff"):
            print(f"page {page} 无数据，停止", flush=True)
            break
        for item in data["data"]["diff"]:
            code, market, name = str(item["f12"]), str(item["f13"]), item["f14"]
            if "ST" in name.upper() or "退" in name:
                continue
            if code.startswith(("200", "900")):
                continue
            symbols.append(("sh" if market == "1" else "sz") + code)
        page += 1
        time.sleep(0.8)

    uniq = list(dict.fromkeys(symbols))[:target]
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8") as fh:
        fh.write("\n".join(uniq) + "\n")
    print(f"写出 {len(uniq)} 只 → {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())