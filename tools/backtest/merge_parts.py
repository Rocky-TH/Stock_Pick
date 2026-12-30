"""合并分批抓取的日线 CSV：按 symbol,date 去重排序，输出一份全市场样本。

用法：
    python tools/backtest/merge_parts.py \
      tests/backtest/data/klines_all_a.csv tests/backtest/data/klines_all_a_part2.csv \
      -o tests/backtest/data/klines_all_a.csv
"""

from __future__ import annotations

import argparse
import csv


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("inputs", nargs="+")
    parser.add_argument("-o", "--out", required=True)
    args = parser.parse_args()

    rows: dict[tuple[str, str], list[str]] = {}
    header: list[str] | None = None
    for path in args.inputs:
        with open(path, encoding="utf-8", newline="") as fh:
            reader = csv.reader(fh)
            head = next(reader)
            header = header or head
            for row in reader:
                if len(row) < 9:
                    continue
                rows[(row[0], row[1])] = row

    ordered = sorted(rows.values(), key=lambda r: (r[0], r[1]))
    with open(args.out, "w", encoding="utf-8", newline="") as fh:
        writer = csv.writer(fh)
        writer.writerow(header)
        writer.writerows(ordered)
    symbols = len({r[0] for r in ordered})
    print(f"合并 {len(ordered)} 行 / {symbols} 只 → {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
