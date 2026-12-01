package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.FilterRules
import com.stockpick.domain.strategy.model.StrategyMetrics
import java.util.Locale

/**
 * 条件筛选判定：成交额、涨跌幅、量比、回撤、均线多头。
 *
 * 返回淘汰理由（人类可读、可直接摆在详情里），全部通过返回 null。
 * 金额统一折成"亿"，百分比保留一位小数，避免详情里出现 0.0000001 这种数字。
 */
object FilterEvaluator {
    private const val PERCENT = 100.0
    private const val YI = 100_000_000.0

    fun reject(metrics: StrategyMetrics, changePct: Double, rules: FilterRules): String? {
        if (!rules.enabled || !rules.anyCondition) return null
        val reasons = buildList {
            amountReject(metrics.amount, rules)?.let(::add)
            changeReject(changePct, rules)?.let(::add)
            volumeReject(metrics.volRatio, rules)?.let(::add)
            drawdownReject(metrics.drawdownPct, rules)?.let(::add)
            bullReject(metrics, rules)?.let(::add)
        }
        return reasons.takeIf { it.isNotEmpty() }?.joinToString("；")
    }

    private fun amountReject(amount: Double, rules: FilterRules): String? {
        val yi = amount / YI
        val min = rules.minAmount.takeIf { it > 0.0 }
        if (min != null && amount < min) return "成交额 ${one(yi)} 亿 < ${one(min / YI)} 亿"
        val max = rules.maxAmount.takeIf { it > 0.0 }
        if (max != null && amount > max) return "成交额 ${one(yi)} 亿 > ${one(max / YI)} 亿"
        return null
    }

    private fun changeReject(changePct: Double, rules: FilterRules): String? {
        rules.minChangePct?.let { if (changePct < it) return "涨幅 ${one(changePct)}% < ${one(it)}%" }
        rules.maxChangePct?.let { if (changePct > it) return "涨幅 ${one(changePct)}% > ${one(it)}%" }
        return null
    }

    private fun volumeReject(volRatio: Double, rules: FilterRules): String? {
        val min = rules.minVolRatio.takeIf { it > 0.0 } ?: return null
        return if (volRatio < min) "量比 ${one(volRatio)} < ${one(min)}" else null
    }

    private fun drawdownReject(drawdownPct: Double, rules: FilterRules): String? {
        val max = rules.maxDrawdownPct.takeIf { it > 0.0 } ?: return null
        val drop = -drawdownPct
        return if (drop > max) "回撤 ${one(drop)}% > ${one(max)}%" else null
    }

    private fun bullReject(metrics: StrategyMetrics, rules: FilterRules): String? {
        if (!rules.requireBull) return null
        val bull = metrics.ma5 >= metrics.ma20 && metrics.ma20 >= metrics.ma60
        return if (bull) null else "均线非多头（MA5/MA20/MA60）"
    }

    /** 一位小数，中文界面直接读。 */
    private fun one(value: Double): String = String.format(Locale.US, "%.1f", value)
}
