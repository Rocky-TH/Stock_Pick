package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.BuyMode
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.model.StrategyMetrics

/**
 * 三条规则的判定，全部基于"最后一根日线"，不预测、不引入未来数据。
 *
 * 「放量突破」新增的三条过滤（量能倍数、当日涨幅区间、收盘分位）只在参数开启时生效，
 * 参数缺省时行为与 M5 的「均线突破」完全一致。
 */
object RuleEvaluator {
    private const val PERCENT = 100.0
    private const val MIN_SELL_BARS = 2

    /**
     * 均线突破：收盘高于 N 日均线 `breakoutPct` 以上，且 5 日线在 N 日线上方（多头）。
     * 新高突破（`lookback > 0`）：收盘高于前 N 日最高价 `breakoutPct`%，再叠加可选过滤。
     */
    @Suppress("LongParameterList") // 判定需要日线、指标、收盘、涨幅与规则，拆开反而要传更多上下文
    fun pickPassed(
        bars: List<DailyBar>,
        metrics: StrategyMetrics,
        close: Double,
        changePct: Double,
        rules: PickRules,
    ): Boolean {
        if (!rules.enabled) return false
        if (rules.volumeMultiple > 0.0) {
            val volume = bars.last().volume.toDouble()
            if (metrics.avgVolume20 <= 0.0 || volume < metrics.avgVolume20 * rules.volumeMultiple) return false
        }
        if (rules.changeMinPct != null && changePct < rules.changeMinPct) return false
        if (rules.changeMaxPct != null && changePct > rules.changeMaxPct) return false
        if (rules.closePosMin > 0.0 && metrics.closePos < rules.closePosMin) return false
        if (rules.lookback > 0) {
            if (metrics.priorHigh <= 0.0) return false
            val threshold = metrics.priorHigh * (1.0 + rules.breakoutPct / PERCENT)
            return close > threshold && metrics.ma5 > metrics.ma20
        }
        val threshold = metrics.ma20 * (1.0 + rules.breakoutPct / PERCENT)
        return close > threshold && metrics.ma5 > metrics.ma20
    }

    /** 回踩买点：收盘回落到 5 日线下方 `pullbackPct` 以上，但仍在 20 日线上方。 */
    fun buyHit(metrics: StrategyMetrics, close: Double, rules: BuyRules): Boolean {
        if (!rules.enabled || rules.mode != BuyMode.PULLBACK) return false
        val trigger = metrics.ma5 * (1.0 - rules.pullbackPct / PERCENT)
        return close <= trigger && close > metrics.ma20
    }

    /**
     * 止损/止盈/跌破均线：有真实持仓成本就用它，没有才退化为 `holdingDays` 前的收盘价模拟成本。
     * 返回命中的卖出信号（可能为空，也可能同时命中）。
     */
    fun sellHits(
        bars: List<DailyBar>,
        rules: SellRules,
        costPrice: Double? = null,
    ): List<SignalTag> {
        if (!rules.enabled || bars.size < MIN_SELL_BARS) return emptyList()
        val cost = costPrice?.takeIf { it > 0.0 } ?: simulatedCost(bars, rules)
        val close = bars.last().close
        val pnl = Indicators.changeRatio(close, cost) * PERCENT
        val tags = mutableListOf<SignalTag>()
        if (pnl <= -rules.stopLossPct) tags += SignalTag.SELL_STOP
        if (pnl >= rules.takeProfitPct) tags += SignalTag.SELL_TAKE
        if (rules.breakMaDays > 0 && pnl > -rules.stopLossPct) {
            val ma = Indicators.ma(bars, rules.breakMaDays)
            if (ma != null && close < ma) tags += SignalTag.SELL_BREAK
        }
        return tags
    }

    private fun simulatedCost(bars: List<DailyBar>, rules: SellRules): Double {
        val index = bars.size - rules.holdingDays - 1
        return bars[index.coerceAtLeast(0)].close
    }
}