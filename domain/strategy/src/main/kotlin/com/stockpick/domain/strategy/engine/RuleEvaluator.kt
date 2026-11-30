package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.model.StrategyMetrics

/**
 * 三条规则的具体判定，全部基于"最后一根日线"，不预测、不引入未来数据。
 */
object RuleEvaluator {
    private const val PERCENT = 100.0
    private const val MIN_SELL_BARS = 2

    /**
     * 均线突破：收盘高于 N 日均线 `breakoutPct` 以上，且 5 日线在 N 日线上方（多头）。
     */
    fun pickPassed(metrics: StrategyMetrics, close: Double, rules: PickRules): Boolean {
        if (!rules.enabled) return false
        val threshold = metrics.ma20 * (1.0 + rules.breakoutPct / PERCENT)
        return close > threshold && metrics.ma5 > metrics.ma20
    }

    /** 回踩买点：收盘回落到 5 日线下方 `pullbackPct` 以上，但仍在 20 日线上方。 */
    fun buyHit(metrics: StrategyMetrics, close: Double, rules: BuyRules): Boolean {
        if (!rules.enabled) return false
        val trigger = metrics.ma5 * (1.0 - rules.pullbackPct / PERCENT)
        return close <= trigger && close > metrics.ma20
    }

    /**
     * 止损/止盈：有真实持仓成本就用它，没有才退化为 `holdingDays` 前的收盘价模拟成本。
     * 返回命中的卖出信号（可能为空，也可能同时命中）。
     */
    fun sellHits(bars: List<DailyBar>, rules: SellRules, costPrice: Double? = null): List<SignalTag> {
        if (!rules.enabled || bars.size < MIN_SELL_BARS) return emptyList()
        val cost = costPrice?.takeIf { it > 0.0 } ?: simulatedCost(bars, rules)
        val close = bars.last().close
        val pnl = Indicators.changeRatio(close, cost) * PERCENT
        val tags = mutableListOf<SignalTag>()
        if (pnl <= -rules.stopLossPct) tags += SignalTag.SELL_STOP
        if (pnl >= rules.takeProfitPct) tags += SignalTag.SELL_TAKE
        return tags
    }

    private fun simulatedCost(bars: List<DailyBar>, rules: SellRules): Double {
        val index = bars.size - rules.holdingDays - 1
        return bars[index.coerceAtLeast(0)].close
    }
}
