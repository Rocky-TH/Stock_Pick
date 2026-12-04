# 回测数据集

这里放 M10 回测用的日线数据与运行产物。**CSV 不进仓库**（`.gitignore` 已排除，约 10 MB），用脚本重跑即可重建。

## 目录

| 路径 | 内容 | 是否入库 |
| --- | --- | --- |
| `data/klines_2026.csv` | 1012 只样本的 2026-06-01~12-04 前复权日线，约 128,874 行 | 否 |
| `data/index_000300.csv` | 沪深 300 日线（新浪源），用于指数闸门实验 | 否 |
| `out/*.md` | 回测/网格输出（`gradle :domain:strategy:backtest --out ...` 生成） | 否 |

`data/klines_em_partial.csv` 是东财限流前抓到的半成品（只有 002/000/001 板块），弃用，不要用它复算。

## 重建

```powershell
cd D:\Project\stock_pick
python tools\backtest\fetch_tencent.py --seed-every 5 --workers 6   # 约 30 秒
```

脚本按 `app/src/main/assets/universe_seed.json` 等距抽样（`every=5`），剔除 ST/退市/B 股，走腾讯 `fqkline` 拉 128 根前复权日线；指数走新浪 `CN_MarketData.getKLineData`（腾讯指数接口被 WAF 501 拦）。

## 口径提醒

- 回测只读当日及以前的 K 线，次日开盘成交，双边成本 0.25%。
- 开盘高于信号收盘 5% 以上、或接近涨停，一律放弃开仓。
- 20 日均量**含当日**（与 Python 原型「不含当日」不同），这是两边笔数差异的主要来源。