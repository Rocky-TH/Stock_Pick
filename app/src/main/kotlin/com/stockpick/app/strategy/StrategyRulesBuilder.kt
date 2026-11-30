package com.stockpick.app.strategy

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.RuleParams
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.StrategyRules

/**
 * 管理页策略 → 引擎规则。停用或缺失的类别按"不参与"处理，
 * 而不是偷偷用默认值，否则用户在页面上关掉的规则会继续生效。
 */
object StrategyRulesBuilder {
    fun from(strategies: List<StrategyItem>): StrategyRules {
        val pick = enabled(strategies, StrategyCategory.PICK)
        val score = enabled(strategies, StrategyCategory.SCORE)
        val buy = enabled(strategies, StrategyCategory.BUY)
        val sell = enabled(strategies, StrategyCategory.SELL)
        return StrategyRules(
            pick = pick?.let { RuleParams.pick(it.params) } ?: PickRules(enabled = false),
            score = score?.let { RuleParams.score(it.params) } ?: ScoreRules(),
            buy = buy?.let { RuleParams.buy(it.params) } ?: BuyRules(enabled = false),
            sell = sell?.let { RuleParams.sell(it.params) } ?: SellRules(enabled = false),
        )
    }

    /** 运行结果页顶部的一句话说明，直接来自规则对象，避免 UI 手抄参数。 */
    fun describe(rules: StrategyRules): String {
        val parts = mutableListOf<String>()
        if (rules.pick.enabled) {
            parts += "选股 ${rules.pick.period}日突破${trim(rules.pick.breakoutPct)}%"
        }
        if (rules.buy.enabled) parts += "回踩${trim(rules.buy.pullbackPct)}%"
        if (rules.sell.enabled) {
            parts += "止损${trim(rules.sell.stopLossPct)}%/止盈${trim(rules.sell.takeProfitPct)}%"
        }
        parts += "权重 ${weightText(rules.score)}"
        return parts.joinToString(" · ")
    }

    /** 四因子权重，管理页改了这里会同步变，便于核对"改参数是否真的生效"。 */
    private fun weightText(score: ScoreRules): String =
        "趋势${trim(score.trendWeight)}/动量${trim(score.momentumWeight)}" +
            "/量能${trim(score.volumeWeight)}/位置${trim(score.positionWeight)}"

    private fun enabled(strategies: List<StrategyItem>, category: StrategyCategory): StrategyItem? =
        strategies.firstOrNull { it.category == category && it.enabled }

    private fun trim(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

    /** 供失败提示使用：策略一条都没启用时提醒用户先开策略。 */
    fun hasAnyEnabled(strategies: List<StrategyItem>): Boolean =
        strategies.any { it.enabled && it.category != StrategyCategory.SCORE }
}

/** 运行结果：一次批量分析的完整记录。 */
data class RunReport(
    val results: List<com.stockpick.domain.strategy.model.StrategyResult>,
    val analyzed: Int,
    val failed: Int,
    val failureSample: String? = null,
    /** 失败分类汇总，例如「网络 5087 · 日线不足 1」；只有一条原因时为空。 */
    val failureBreakdown: String? = null,    val picked: Int,
    val elapsedMs: Long,
    val rulesText: String,
    val poolName: String = "",
    val heldCount: Int = 0,
    val fullPool: Boolean = false,
)

/** 空结果/空池时的统一失败封装。 */
internal fun emptyPoolFailure(): Outcome<Nothing> =
    Outcome.Failure(com.stockpick.core.common.AppError.InvalidConfig("pool", "股票池为空或成分未就绪"))

