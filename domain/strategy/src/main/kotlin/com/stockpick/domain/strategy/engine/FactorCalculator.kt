package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.StrategyMetrics

/**
 * 技术因子计算：趋势、5 日动量、量比、60 日位置，外加「突破强度」与「量能爆发」两维。
 * 每个因子先归一化到 0..100，再按权重加权，避免不同量纲直接相加。
 */
object FactorCalculator {
    const val SHORT_MA = 5
    const val MID_MA = 20
    const val LONG_MA = 60
    const val PRIOR_HIGH_DEFAULT = 15

    /** 突破强度归一化：收盘高出前高 5% 记满分。 */
    private const val BREAKOUT_FULL = 0.05

    /** 量能爆发归一化：当日量能达到 20 日均量的 3 倍记满分。 */
    private const val SURGE_SPAN = 2.0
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
    fun metrics(bars: List<DailyBar>, priorHighDays: Int = PRIOR_HIGH_DEFAULT): StrategyMetrics {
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
        val priorHigh = Indicators.priorHigh(bars, priorHighDays.coerceAtLeast(1)) ?: 0.0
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
            priorHigh = priorHigh,
            avgVolume20 = Indicators.averageVolume(bars, MID_MA),
            closePos = Indicators.closePosition(bars.last()),
            close = close,
        )
    }

    /** 加权得分，0..100；权重合计为 0 时返回 0。 */
    fun score(metrics: StrategyMetrics, rules: ScoreRules): Double =
        breakdown(metrics, rules).sumOf { it.second }

    /**
     * 各维度实得分数（已乘权重、已归一），合计即 [score]。
     *
     * 用于「这条打分策略为什么给这么多分」——只看总分会误判是权重配错还是某一维拖后腿。
     * 权重为 0 的维度不出现在结果里。
     */
    fun breakdown(metrics: StrategyMetrics, rules: ScoreRules): List<Pair<String, Double>> {
        val weights = listOf(
            Triple("趋势", rules.trendWeight, trendScore(metrics.trend)),
            Triple("动量", rules.momentumWeight, momentumScore(metrics.momentum5)),
            Triple("量能", rules.volumeWeight, volumeScore(metrics.volRatio)),
            Triple("位置", rules.positionWeight, positionScore(metrics.position)),
            Triple("突破", rules.breakoutWeight, breakoutScore(metrics)),
            Triple("爆发", rules.surgeWeight, surgeScore(metrics.volRatio)),
        ).filter { it.second > 0.0 }
        val totalWeight = weights.sumOf { it.second }
        if (totalWeight <= 0.0) return emptyList()
        return weights.map { (label, weight, sub) -> label to weight * sub / totalWeight }
    }

    /** 突破强度：收盘相对前高的超出幅度，未突破记 0。 */
    private fun breakoutScore(metrics: StrategyMetrics): Double {
        if (metrics.priorHigh <= 0.0 || metrics.close <= 0.0) return 0.0
        val gap = metrics.close / metrics.priorHigh - 1.0
        return Indicators.clamp(gap / BREAKOUT_FULL, 0.0, 1.0) * PERCENT
    }

    private fun surgeScore(volRatio: Double): Double =
        Indicators.clamp((volRatio - VOL_RATIO_FLOOR) / SURGE_SPAN, 0.0, 1.0) * PERCENT

    private fun trendScore(trend: Double): Double =
        Indicators.clamp(trend / TREND_FULL, 0.0, 1.0) * PERCENT

    private fun momentumScore(momentum: Double): Double =
        Indicators.clamp((momentum - MOMENTUM_FLOOR) / MOMENTUM_SPAN, 0.0, 1.0) * PERCENT

    private fun volumeScore(volRatio: Double): Double =
        Indicators.clamp((volRatio - VOL_RATIO_FLOOR) / VOL_RATIO_SPAN, 0.0, 1.0) * PERCENT

    private fun positionScore(position: Double): Double =
        Indicators.clamp(1.0 - kotlin.math.abs(position - IDEAL_POSITION) / POSITION_SPAN, 0.0, 1.0) * PERCENT
}