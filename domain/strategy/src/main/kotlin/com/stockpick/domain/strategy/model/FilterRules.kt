package com.stockpick.domain.strategy.model

/**
 * 条件筛选：用缓存日线上的成交额、涨跌幅、量比、回撤、均线排列做"粗筛"。
 *
 * 0 / null 一律表示该条件不启用——用户没填的条件不能悄悄把票筛没。
 * 全部条件都基于最后一根日线与前 60 根，不引入未来数据。
 */
data class FilterRules(
    val enabled: Boolean = false,
    /** 最近一根成交额下限（元）；Tencent 源无成交额字段时按 收盘价×成交量×100 估算。 */
    val minAmount: Double = 0.0,
    /** 成交额上限（元），0 表示不限。 */
    val maxAmount: Double = 0.0,
    val minChangePct: Double? = null,
    val maxChangePct: Double? = null,
    val minVolRatio: Double = 0.0,
    /** 距 60 日最高收盘的回撤上限（%），0 表示不限。 */
    val maxDrawdownPct: Double = 0.0,
    /** 均线多头：收盘 > MA5 > MA20 > MA60。 */
    val requireBull: Boolean = false,
) {
    /** 是否至少启用了一个条件；只把开关打开而条件全空时，不应改变任何结果。 */
    val anyCondition: Boolean
        get() = minAmount > 0.0 || maxAmount > 0.0 || minChangePct != null || maxChangePct != null ||
            minVolRatio > 0.0 || maxDrawdownPct > 0.0 || requireBull
}
