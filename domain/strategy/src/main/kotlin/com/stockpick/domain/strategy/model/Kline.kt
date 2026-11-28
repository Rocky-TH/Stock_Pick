package com.stockpick.domain.strategy.model

import java.time.LocalDate

/**
 * 一根日线。字段顺序对应东财 `f51,f52,f53,f54,f55,f56`：
 * 日期、开盘、收盘、最高、最低、成交量（手）、成交额。
 */
data class DailyBar(
    val date: LocalDate,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Long,
    val amount: Double,
)

/** 单只标的的日线序列，按日期升序。 */
data class KlineSeries(
    val code: String,
    val name: String? = null,
    val bars: List<DailyBar>,
) {
    val last: DailyBar? get() = bars.lastOrNull()
}
