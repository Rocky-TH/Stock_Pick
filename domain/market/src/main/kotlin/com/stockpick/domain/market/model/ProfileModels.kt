package com.stockpick.domain.market.model

/**
 * 个股行情档案：股票池筛选 + 个股详情要用的字段。
 *
 * 除价格/市值/行业外，其余字段都是东财批量报价同一份报文里带的（`f3/f4/f5/f6/f7/f8/f9/f10/f15~f18/f23`），
 * 不额外发请求。默认值 0 表示「该字段缺失」，界面按「—」显示。
 */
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
    /** 昨收，单位：元。 */
    val prevClose: Double = 0.0,
    val open: Double = 0.0,
    val high: Double = 0.0,
    val low: Double = 0.0,
    /** 涨跌幅，百分数（1.89 表示 +1.89%）。 */
    val changePct: Double = 0.0,
    /** 成交量，单位：手。 */
    val volumeLots: Long = 0L,
    /** 成交额，单位：元。 */
    val amount: Double = 0.0,
    /** 换手率，百分数。 */
    val turnoverRate: Double = 0.0,
    /** 振幅，百分数。 */
    val amplitude: Double = 0.0,
    /** 市盈率（动），缺失为 0。 */
    val pe: Double = 0.0,
    /** 市净率，缺失为 0。 */
    val pb: Double = 0.0,
    /** 量比。 */
    val volumeRatio: Double = 0.0,
) {
    /** 总市值折算成「亿元」，筛选与展示统一用这个口径。 */
    val marketCapYi: Double get() = marketCap / YI

    /** 成交额折算成「亿元」。 */
    val amountYi: Double get() = amount / YI

    /** 成交量按「万手」展示。 */
    val volumeWanLots: Double get() = volumeLots / WAN

    /**
     * 是否带当日行情明细。
     *
     * M8 及更早写进库的行只有价格/市值/行业，升级后这些列全是 0；
     * 用「昨收或今开有没有值」判断，旧行据此当作缺失再补抓一次。
     */
    val hasQuoteDetail: Boolean get() = prevClose > 0.0 || open > 0.0

    companion object {
        const val YI = 100_000_000.0
        const val WAN = 10_000.0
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