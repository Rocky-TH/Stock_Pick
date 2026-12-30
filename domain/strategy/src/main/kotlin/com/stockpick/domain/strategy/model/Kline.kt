package com.stockpick.domain.strategy.model

import java.time.LocalDate

/**
 * 一根日线。字段顺序对应东财 `f51,f52,f53,f54,f55,f56`：
 * 日期、开盘、收盘、最高、最低、成交量（手）、成交额。
 */
/**
 * [turnoverRate] 是当日换手率（%），东财 `f61` 有、腾讯 `qfqday` 没有；缺失按 0 记，
 * 回测里和 [QuoteFacts.turnoverRate] 的「0 = 库里没有」口径一致。
 */
data class DailyBar(
    val date: LocalDate,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Long,
    val amount: Double,
    val turnoverRate: Double = 0.0,
)

/** 单只标的的日线序列，按日期升序。 */
data class KlineSeries(
    val code: String,
    val name: String? = null,
    val bars: List<DailyBar>,
) {
    val last: DailyBar? get() = bars.lastOrNull()
}
