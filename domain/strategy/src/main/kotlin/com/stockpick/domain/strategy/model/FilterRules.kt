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
    /** 换手率下限（%），0 表示不限。 */
    val minTurnoverRate: Double = 0.0,
    /** 换手率上限（%），0 表示不限。 */
    val maxTurnoverRate: Double = 0.0,
    /** 市盈率（动）下限，0 表示不限；亏损股 PE 为负，按数值比较。 */
    val minPe: Double = 0.0,
    /** 市盈率上限，0 表示不限；想排除高估值就填这里。 */
    val maxPe: Double = 0.0,
    /** 市净率下限，0 表示不限。 */
    val minPb: Double = 0.0,
    /** 市净率上限，0 表示不限。 */
    val maxPb: Double = 0.0,
) {
    /** 是否至少启用了一个条件；只把开关打开而条件全空时，不应改变任何结果。 */
    val anyCondition: Boolean
        get() = minAmount > 0.0 || maxAmount > 0.0 || minChangePct != null || maxChangePct != null ||
            minVolRatio > 0.0 || maxDrawdownPct > 0.0 || requireBull || quoteCondition

    /** 是否用到了换手率 / PE / PB —— 这三项不在日线里，要从行情档案取。 */
    val quoteCondition: Boolean
        get() = minTurnoverRate > 0.0 || maxTurnoverRate > 0.0 ||
            minPe != 0.0 || maxPe != 0.0 || minPb != 0.0 || maxPb != 0.0
}

/**
 * 档案侧的三个估值/活跃度字段，条件筛选用。
 *
 * 0 表示「库里没有这个字段」，与「值为 0」区分开：换手率/PE/PB 为 0 在真实行情里不存在，
 * 因此缺失一律按 0 传进来，判定时给出「缺失」而不是「不满足」。
 */
data class QuoteFacts(
    val turnoverRate: Double = 0.0,
    val pe: Double = 0.0,
    val pb: Double = 0.0,
) {
    val hasAny: Boolean get() = turnoverRate > 0.0 || pe != 0.0 || pb != 0.0
}
