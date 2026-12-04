package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.FilterRules
import com.stockpick.domain.strategy.model.QuoteFacts
import com.stockpick.domain.strategy.model.StrategyMetrics
import java.util.Locale

/**
 * 条件筛选判定：成交额、涨跌幅、量比、回撤、均线多头、换手率、PE、PB。
 *
 * 返回淘汰理由（人类可读、可直接摆在详情里），全部通过返回 null。
 * 金额统一折成"亿"，百分比保留一位小数，避免详情里出现 0.0000001 这种数字。
 *
 * 换手率 / PE / PB 来自行情档案，缺失（0）时给出「缺失」理由而不是「不满足」，
 * 用户能一眼看出是数据没入库，还是这只票真的不达标。
 */
@Suppress("TooManyFunctions") // 每个条件一段判定，拆类会把理由拼接的顺序拆散
object FilterEvaluator {
    private const val PERCENT = 100.0
    private const val YI = 100_000_000.0

    @Suppress("LongParameterList") // 判定入参就是「技术指标 + 当日涨幅 + 规则 + 档案三字段」
    fun reject(
        metrics: StrategyMetrics,
        changePct: Double,
        rules: FilterRules,
        facts: QuoteFacts = QuoteFacts(),
    ): String? {
        if (!rules.enabled || !rules.anyCondition) return null
        val reasons = buildList {
            amountReject(metrics.amount, rules)?.let(::add)
            changeReject(changePct, rules)?.let(::add)
            volumeReject(metrics.volRatio, rules)?.let(::add)
            drawdownReject(metrics.drawdownPct, rules)?.let(::add)
            bullReject(metrics, rules)?.let(::add)
            turnoverReject(facts.turnoverRate, rules)?.let(::add)
            peReject(facts.pe, rules)?.let(::add)
            pbReject(facts.pb, rules)?.let(::add)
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

    /** 换手率：0 视为库里没有，条件启用时按缺失淘汰，避免把停牌/未入库的票当合格。 */
    private fun turnoverReject(turnover: Double, rules: FilterRules): String? {
        val min = rules.minTurnoverRate.takeIf { it > 0.0 }
        val max = rules.maxTurnoverRate.takeIf { it > 0.0 }
        if (min == null && max == null) return null
        if (turnover <= 0.0) return "换手率缺失"
        if (min != null && turnover < min) return "换手率 ${one(turnover)}% < ${one(min)}%"
        if (max != null && turnover > max) return "换手率 ${one(turnover)}% > ${one(max)}%"
        return null
    }

    /** PE：允许负值（亏损股），只有 0 才算缺失。 */
    private fun peReject(pe: Double, rules: FilterRules): String? {
        val min = rules.minPe.takeIf { it != 0.0 }
        val max = rules.maxPe.takeIf { it != 0.0 }
        if (min == null && max == null) return null
        if (pe == 0.0) return "PE 缺失"
        if (min != null && pe < min) return "PE ${one(pe)} < ${one(min)}"
        if (max != null && pe > max) return "PE ${one(pe)} > ${one(max)}"
        return null
    }

    private fun pbReject(pb: Double, rules: FilterRules): String? {
        val min = rules.minPb.takeIf { it != 0.0 }
        val max = rules.maxPb.takeIf { it != 0.0 }
        if (min == null && max == null) return null
        if (pb == 0.0) return "PB 缺失"
        if (min != null && pb < min) return "PB ${two(pb)} < ${two(min)}"
        if (max != null && pb > max) return "PB ${two(pb)} > ${two(max)}"
        return null
    }

    /** 一位小数，中文界面直接读。 */
    private fun one(value: Double): String = String.format(Locale.US, "%.1f", value)

    /** PB 多在 0~10 之间，两位小数更有区分度。 */
    private fun two(value: Double): String = String.format(Locale.US, "%.2f", value)
}