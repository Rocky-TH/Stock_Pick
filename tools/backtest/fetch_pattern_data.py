"""抓 4 只样本股与沪深300 的近 5 年日线，供个股模式识别使用。

腾讯 `fqkline` 对个股可取上千根前复权日线（`param=sz002281,day,,,1300,qfq`）；
指数 `sh000300` 在腾讯侧会被 WAF 拦（历史经验），改用新浪 `CN_MarketDataService.getKLineData`。
新浪不返回成交额，成交额按 `收盘 × 成交量 × 100` 估算；换手率这里不需要。

用法：
    python tools/backtest/fetch_pattern_data.py
"""

from __future__ import annotations

import csv
import json
import os
import time
import urllib.request

STOCKS = [
    ("002281.SZ", "光迅科技", "sz002281"),
    ("600498.SH", "烽火通信", "sh600498"),
    ("002268.SZ", "电科网安", "sz002268"),
    ("600036.SH", "招商银行", "sh600036"),
]
INDEX_SYMBOL = "000300.SH"
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36",
}
TENCENT = "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param={sym},day,{beg},{end},{bars},qfq"
# 腾讯一次最多回 ~640 根（约 2.5 年），要 5 年得按年分段取再拼接。
SEGMENTS = [
    ("2020-12-01", "2021-12-31"), ("2021-12-01", "2022-12-31"), ("2022-12-01", "2023-12-31"),
    ("2023-12-01", "2024-12-31"), ("2024-12-01", "2025-12-31"), ("2025-12-01", "2026-12-31"),
]
SINA_INDEX = (
    "https://money.finance.sina.com.cn/quotes_service/api/json_v2.php/"
    "CN_MarketData.getKLineData?symbol=sh000300&scale=240&ma=no&datalen={bars}"
)


def http_text(url: str, timeout: int = 25, retries: int = 4) -> str:
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return resp.read().decode("utf-8", "replace")
        except Exception as exc:  # noqa: BLE001 - 网络错误一律退避重试
            last = exc
            time.sleep(1.2 * (attempt + 1))
    raise RuntimeError(f"fetch failed: {url} ({last})")


def parse_tencent(body: str, symbol: str):
    data = json.loads(body).get("data", {}).get(symbol.replace(".", ""), {})
    rows = data.get("qfqday") or data.get("day") or []
    out = []
    for row in rows:
        date, open_, close, high, low, volume = row[0], row[1], row[2], row[3], row[4], row[5]
        out.append((date, float(open_), float(high), float(low), float(close), float(volume)))
    return out


def parse_sina(body: str):
    out = []
    for row in json.loads(body):
        out.append(
            (
                row["day"],
                float(row["open"]),
                float(row["high"]),
                float(row["low"]),
                float(row["close"]),
                float(row["volume"]) / 100.0,  # 新浪按「股」报，折成手
            )
        )
    return out


def main() -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.abspath(os.path.join(here, "..", ".."))
    data_dir = os.path.join(root, "tests/backtest/data")
    os.makedirs(data_dir, exist_ok=True)
    out_path = os.path.join(data_dir, "pattern_5y.csv")
    index_path = os.path.join(data_dir, "index_000300_5y.csv")

    with open(out_path, "w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(["symbol", "name", "date", "open", "high", "low", "close", "volume", "amount", "pct"])
        for symbol, name, tencent_symbol in STOCKS:
            merged = {}
            for beg, end in SEGMENTS:
                url = TENCENT.format(sym=tencent_symbol, beg=beg, end=end, bars=650)
                for row in parse_tencent(http_text(url), tencent_symbol):
                    merged[row[0]] = row
                time.sleep(0.5)
            rows = [merged[key] for key in sorted(merged)]
            prev = None
            for date, open_, high, low, close, volume in rows:
                pct = (close / prev - 1.0) * 100.0 if prev else 0.0
                writer.writerow(
                    [symbol, name, date, f"{open_:.2f}", f"{high:.2f}", f"{low:.2f}",
                     f"{close:.2f}", f"{volume:.0f}", f"{close * volume * 100:.0f}", f"{pct:.2f}"]
                )
                prev = close
            print(f"{symbol} {name}: {len(rows)} 根 {rows[0][0]} ~ {rows[-1][0]}")
            time.sleep(0.6)

    index_rows = parse_sina(http_text(SINA_INDEX.format(bars=1300)))
    index_rows.sort(key=lambda r: r[0])
    with open(index_path, "w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(["symbol", "date", "open", "high", "low", "close", "volume"])
        for date, open_, high, low, close, volume in index_rows:
            writer.writerow([INDEX_SYMBOL, date, f"{open_:.2f}", f"{high:.2f}", f"{low:.2f}",
                             f"{close:.2f}", f"{volume:.0f}"])
    print(f"{INDEX_SYMBOL}: {len(index_rows)} 根 {index_rows[0][0]} ~ {index_rows[-1][0]}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
