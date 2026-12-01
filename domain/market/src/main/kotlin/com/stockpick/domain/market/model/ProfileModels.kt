package com.stockpick.domain.market.model

/** 个股行情档案：股票池筛选要用的字段（价格、总/流通市值、行业）。 */
data class StockProfile(
    val symbol: String,
    val name: String,
    val price: Double,
    /** 总市值，单位：元。 */
    val marketCap: Double,
    /** 流通市值，单位：元；缺失记 0。 */
    val floatMarketCap: Double,
    /** 东财二级行业，例如「白酒Ⅱ」「电池」；缺失为空串。 */
    val industry: String,
) {
    /** 总市值折算成「亿元」，筛选与展示统一用这个口径。 */
    val marketCapYi: Double get() = marketCap / YI

    companion object {
        const val YI = 100_000_000.0
    }
}

/** 一次档案快照：给了哪些、多少来自缓存、多少现抓。 */
data class ProfileSnapshot(
    val profiles: List<StockProfile>,
    val fetchedAt: Long,
    val fromCache: Int,
    val fetched: Int,
)

/** 档案缓存统计，供「缓存」页与股票池添加弹窗展示。 */
data class ProfileStats(
    val covered: Int = 0,
    val fetchedAt: Long = 0L,
    val bytes: Long = 0L,
)
