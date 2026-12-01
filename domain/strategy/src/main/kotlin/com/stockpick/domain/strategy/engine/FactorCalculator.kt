package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.StrategyMetrics

/**
 * 技术因子计算：趋势、5 日动量、量比、60 日位置。
 * 每个因子先归一化到 0..100，再按权重加权，避免不同量纲直接相加。
 */
object FactorCalculator {
    const val SHORT_MA = 5
    const val MID_MA = 20
    const val LONG_MA = 60
    private const val MOMENTUM_LOOKBACK = 5
    private const val PERCENT = 100.0
    private const val TREND_FULL = 0.10
    private const val MOMENTUM_FLOOR = -0.05
    private const val MOMENTUM_SPAN = 0.15
    private const val VOL_RATIO_FLOOR = 1.0
    private const val VOL_RATIO_SPAN = 1.0
    private const val IDEAL_POSITION = 0.75
    private const val POSITION_SPAN = 0.75
    private const val SHORT_VOLUME_WINDOW = 5
    private const val POSITION_MID = 0.5

    /** 需要至少 [LONG_MA] + 2 根才能算齐 60 日指标与当日涨跌。 */
    fun metrics(bars: List<DailyBar>): StrategyMetrics {
        val close = bars.last().close
        val ma5 = Indicators.ma(bars, SHORT_MA) ?: close
        val ma20 = Indicators.ma(bars, MID_MA) ?: close
        val ma60 = Indicators.ma(bars, LONG_MA) ?: close
        val high = Indicators.highest(bars, LONG_MA) ?: close
        val low = Indicators.lowest(bars, LONG_MA) ?: close
        val volRatio = Indicators.averageVolume(bars, SHORT_VOLUME_WINDOW)
            .div(Indicators.averageVolume(bars, MID_MA).takeIf { it > 0.0 } ?: 1.0)
        val position = if (high > low) (close - low) / (high - low) else POSITION_MID
        val momentum = Indicators.changeRatio(close, bars[bars.size - MOMENTUM_LOOKBACK].close)
        val drawdown = Indicators.changeRatio(close, high) * PERCENT
        return StrategyMetrics(
            ma5 = ma5,
            ma20 = ma20,
            ma60 = ma60,
            volRatio = volRatio,
            position = position,
            momentum5 = momentum,
            trend = Indicators.changeRatio(close, ma20),
            amount = bars.last().amount,
            drawdownPct = drawdown,
        )
    }

    /** 四因子加权得分，0..100；权重合计为 0 时回落到默认权重。 */
    fun score(metrics: StrategyMetrics, rules: ScoreRules): Double {
        val weights = listOf(
            rules.trendWeight to trendScore(metrics.trend),
            rules.momentumWeight to momentumScore(metrics.momentum5),
            rules.volumeWeight to volumeScore(metrics.volRatio),
            rules.positionWeight to positionScore(metrics.position),
        )
        val totalWeight = weights.sumOf { it.first }
        if (totalWeight <= 0.0) return 0.0
        return weights.sumOf { it.first * it.second } / totalWeight
    }

    private fun trendScore(trend: Double): Double =
        Indicators.clamp(trend / TREND_FULL, 0.0, 1.0) * PERCENT

    private fun momentumScore(momentum: Double): Double =
        Indicators.clamp((momentum - MOMENTUM_FLOOR) / MOMENTUM_SPAN, 0.0, 1.0) * PERCENT

    private fun volumeScore(volRatio: Double): Double =
        Indicators.clamp((volRatio - VOL_RATIO_FLOOR) / VOL_RATIO_SPAN, 0.0, 1.0) * PERCENT

    private fun positionScore(position: Double): Double =
        Indicators.clamp(1.0 - kotlin.math.abs(position - IDEAL_POSITION) / POSITION_SPAN, 0.0, 1.0) * PERCENT
}
