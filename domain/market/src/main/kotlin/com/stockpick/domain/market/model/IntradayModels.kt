package com.stockpick.domain.market.model

/** 分时图上的一个点：分钟（HH:mm）+ 现价 + 均价 + 该分钟成交量/成交额。 */
data class IntradayPoint(
    val minute: String,
    val price: Double,
    val avgPrice: Double,
    /** 该分钟成交量，单位：手。 */
    val volumeLots: Long,
    /** 该分钟成交额，单位：元。 */
    val amount: Double,
)

/**
 * 某只股票某个交易日的分时序列（东财 `trends2` 一天约 241 个点）。
 *
 * [fromCache] 只是本次读取的出处标记，不入库；写库前统一置 false。
 */
data class IntradaySeries(
    val symbol: String,
    val tradeDate: String,
    val prevClose: Double,
    val points: List<IntradayPoint>,
    val fetchedAt: Long,
    val fromCache: Boolean = false,
) {
    val lastPrice: Double get() = points.lastOrNull()?.price ?: 0.0

    val changePct: Double
        get() = if (prevClose > 0.0 && points.isNotEmpty()) (lastPrice / prevClose - 1.0) * PERCENT else 0.0

    val totalVolumeLots: Long get() = points.sumOf { it.volumeLots }

    val totalAmount: Double get() = points.sumOf { it.amount }

    companion object {
        const val PERCENT = 100.0
    }
}

/**
 * 北向（沪深港通）个股持股。
 *
 * 口径说明：交易所自 2024-08 起不再披露北向实时净买入与每日个股持股，
 * 目前公开可得的个股口径是**季度**持股（东财 `RPT_MUTUAL_HOLDSTOCKNORTH_STA`），
 * 所以这里带 [reportDate]（报告期），界面必须显示，不能当成实时资金流。
 */
data class NorthboundHolding(
    val symbol: String,
    /** 报告期，形如 `2026-09-30`。 */
    val reportDate: String,
    val shares: Long,
    /** 持股占流通股比例，百分数。 */
    val ratio: Double,
    /** 持股市值，单位：元。 */
    val marketCap: Double,
    val fetchedAt: Long,
)

/** 一次北向查询：给了哪些、多少来自库、多少现抓。 */
data class NorthboundSnapshot(
    val holdings: List<NorthboundHolding>,
    val fromCache: Int,
    val fetched: Int,
)

/** 本地股票库的规模与最近同步时间，供「缓存」页展示。 */
data class StockDbStats(
    val profiles: Int = 0,
    val universe: Int = 0,
    val intradaySymbols: Int = 0,
    val northbound: Int = 0,
    val bytes: Long = 0L,
    val lastSyncAt: Long = 0L,
)

/** 一次定时同步的结果，用于界面提示「这次抓了多少、命中多少」。 */
data class SyncReport(
    val symbols: Int = 0,
    val profilesFetched: Int = 0,
    val intradayCached: Int = 0,
    val intradayFetched: Int = 0,
    val northboundCached: Int = 0,
    val northboundFetched: Int = 0,
    val failed: Int = 0,
    val at: Long = 0L,
    /** 本轮清掉分时的代码数：来自关掉「保留本地数据」的股票池。 */
    val intradayPurged: Int = 0,
    /** 参与分时同步的池数 / 因开关关闭被排除的池数。 */
    val intradayPools: Int = 0,
    val excludedPools: Int = 0,
    /** 北向是否在本轮做了「当日首次刷新」；同一交易日的后续轮次为 false。 */
    val northboundDailyRefreshed: Boolean = false,
)