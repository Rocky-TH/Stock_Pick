package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.DailyBar

/** 纯函数技术指标，输入升序日线，输出最后一天的指标值。 */
object Indicators {
    /** 最后 [period] 根收盘均价；数据不足返回 null。 */
    fun ma(bars: List<DailyBar>, period: Int): Double? {
        if (period <= 0 || bars.size < period) return null
        return bars.takeLast(period).sumOf { it.close } / period
    }

    /** 最后 [period] 根内的最高价。 */
    fun highest(bars: List<DailyBar>, period: Int): Double? {
        if (period <= 0 || bars.size < period) return null
        return bars.takeLast(period).maxOf { it.high }
    }

    /** 最后 [period] 根内的最低价。 */
    fun lowest(bars: List<DailyBar>, period: Int): Double? {
        if (period <= 0 || bars.size < period) return null
        return bars.takeLast(period).minOf { it.low }
    }

    /** 最近 [period] 根的日均成交量（手）。 */
    fun averageVolume(bars: List<DailyBar>, period: Int): Double {
        if (period <= 0 || bars.size < period) return 0.0
        return bars.takeLast(period).sumOf { it.volume }.toDouble() / period
    }

    /** 涨跌比例：`value / base - 1`，base 非正时返回 0。 */
    fun changeRatio(value: Double, base: Double): Double = if (base <= 0.0) 0.0 else value / base - 1.0

    /** 前 [period] 根（不含最后一根）的最高价；数据不足返回 null。 */
    fun priorHigh(bars: List<DailyBar>, period: Int): Double? {
        if (period <= 0 || bars.size < period + 1) return null
        return bars.subList(bars.size - period - 1, bars.size - 1).maxOf { it.high }
    }

    /** 收盘价在当日振幅中的位置：0=最低、1=最高；一字板返回 0.5。 */
    fun closePosition(bar: DailyBar): Double {
        val range = bar.high - bar.low
        if (range <= 0.0) return 0.5
        return ((bar.close - bar.low) / range).coerceIn(0.0, 1.0)
    }

    fun clamp(value: Double, min: Double, max: Double): Double = value.coerceIn(min, max)
}
