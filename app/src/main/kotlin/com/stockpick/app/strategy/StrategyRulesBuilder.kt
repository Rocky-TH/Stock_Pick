package com.stockpick.app.strategy

import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.manage.model.StrategyScope
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.strategy.model.BuyMode
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.FilterRules
import com.stockpick.domain.strategy.model.HintKind
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.RuleParams
import com.stockpick.domain.strategy.model.RuleSpec
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.StrategyResult
import com.stockpick.domain.strategy.model.StrategyRules

/**
 * 管理页策略 → 引擎规则。停用或缺失的类别按"不参与"处理，
 * 而不是偷偷用默认值，否则用户在页面上关掉的规则会继续生效。
 */
@Suppress("TooManyFunctions") // 五类各自的文案 + 绑定解析，拆类会让"同一套规则文案"分散到多处
object StrategyRulesBuilder {
    fun from(strategies: List<StrategyItem>): StrategyRules {
        val pick = enabled(strategies, StrategyCategory.PICK)
        val filter = enabled(strategies, StrategyCategory.FILTER)
        val score = enabled(strategies, StrategyCategory.SCORE)
        val buy = enabled(strategies, StrategyCategory.BUY)
        val sell = enabled(strategies, StrategyCategory.SELL)
        return StrategyRules(
            pick = pick?.let { RuleParams.pick(it.params) } ?: PickRules(enabled = false),
            filter = filter?.let { RuleParams.filter(it.params) } ?: FilterRules(enabled = false),
            score = score?.let { RuleParams.score(it.params) } ?: ScoreRules(),
            buy = buy?.let { RuleParams.buy(it.params) } ?: BuyRules(enabled = false),
            sell = sell?.let { RuleParams.sell(it.params) } ?: SellRules(enabled = false),
        )
    }

    /**
     * 某只股票实际生效的策略清单：**专属策略替换同类全局策略**，其余照旧。
     *
     * 「不同股票用不同策略/参数」的落地口径（M35）：一条策略的 [StrategyItem.symbols]
     * 非空，就只对这几只股票生效；某类别里只要出现针对本股的专属策略，
     * 同类的全局/池绑定策略对这只股票**让位**（不是叠加）——两条选股规则叠加会把条件越叠越死，
     * 用户看到的「这只票的专属参数」也会被另一条悄悄改掉。
     *
     * 专属策略的启用状态照旧（停用即不生效）；池绑定已强制启用的照旧生效。
     */
    fun forSymbol(strategies: List<StrategyItem>, symbol: String): List<StrategyItem> =
        StrategyScope.forSymbol(strategies, symbol)

    /** 某只股票用到的策略里有没有「专属」条目，结果页据此提示「含个股专属策略」。 */
    fun hasScoped(strategies: List<StrategyItem>, symbol: String): Boolean =
        StrategyScope.hasScoped(strategies, symbol)

    /**
     * 某个股票池实际生效的策略清单。
     *
     * - 池没绑定（[StockPool.strategyIds] 为空）：跟随全局启用状态，行为与 M24 之前一致；
     * - 池绑定了五类策略：只取这几条，并**强制视为启用**——绑定本身就是"这个池要跑它"，
     *   不该因为全局关掉就悄悄变成空规则。绑定策略已删除的自然被过滤掉；
     * - 池只绑了尾盘战法（[StrategyCategory.TAIL]）：五类**仍然跟随全局**。尾盘条目表达的是
     *   "这个池参与尾盘扫描"，不是"这个池不跑盘中策略"，混进来会让该池的五类规则整体消失。
     */
    fun effective(strategies: List<StrategyItem>, pool: StockPool?): List<StrategyItem> {
        val ids = pool?.strategyIds.orEmpty().toSet()
        if (ids.isEmpty()) return strategies
        val combined = strategies.filter { it.id in ids && it.category.inCombined }
        if (combined.isEmpty()) return strategies
        val tail = strategies.filter { it.id in ids && it.category == StrategyCategory.TAIL }
        return (combined + tail).map { it.copy(enabled = true) }
    }

    /** 绑定说明：「跟随全局」或「绑定 2 条：放量突破、短线快打」，池卡片与运行摘要共用。 */
    fun bindingText(strategies: List<StrategyItem>, pool: StockPool?): String {
        val ids = pool?.strategyIds.orEmpty()
        if (ids.isEmpty()) return FOLLOW_GLOBAL
        val names = strategies.filter { it.id in ids.toSet() }.map { it.name }
        if (names.isEmpty()) return "绑定已失效（策略被删除）"
        return "绑定 ${names.size} 条：${names.joinToString("、")}"
    }

    /** 池卡片上用的一行短说明：「跟随全局」或「绑定 2 条」。 */
    fun bindingSummary(strategies: List<StrategyItem>, pool: StockPool): String {
        val ids = pool.strategyIds.toSet()
        if (ids.isEmpty()) return FOLLOW_GLOBAL
        val count = strategies.count { it.id in ids }
        // 绑的策略全被删掉时要说清"绑定失效"，不能显示成 0 条让人以为没绑过
        return if (count == 0) "绑定已失效" else "绑定 $count 条"
    }

    const val FOLLOW_GLOBAL = "跟随全局"

    /** 运行结果页顶部的一句话说明，直接来自规则对象，避免 UI 手抄参数。 */
    fun describe(rules: StrategyRules): String {
        val parts = mutableListOf<String>()
        pickText(rules.pick)?.let(parts::addAll)
        filterText(rules.filter)?.let(parts::add)
        if (rules.buy.enabled) {
            parts += when (rules.buy.mode) {
                BuyMode.NEXT_OPEN -> buyText(rules.buy)
                BuyMode.PULLBACK -> "回踩${trim(rules.buy.pullbackPct)}%"
            }
        }
        if (rules.sell.enabled) {
            parts += "止损${trim(rules.sell.stopLossPct)}%/止盈${trim(rules.sell.takeProfitPct)}%"
            if (rules.sell.holdingDays > 0) parts += "持有≤${rules.sell.holdingDays}日"
            if (rules.sell.breakMaDays > 0) parts += "破${rules.sell.breakMaDays}日线离场"
        }
        parts += "权重 ${weightText(rules.score)}"
        return parts.joinToString(" · ")
    }

    /** 选股那一段：突破口径 + 量能区间 + 涨幅区间 + 收盘分位 + 距 MA20 窗口。 */
    private fun pickText(pick: PickRules): List<String>? {
        if (!pick.enabled) return null
        val parts = mutableListOf<String>()
        parts += if (pick.lookback > 0) {
            "选股 ${pick.lookback}日新高+${trim(pick.breakoutPct)}%"
        } else {
            "选股 ${pick.period}日突破${trim(pick.breakoutPct)}%"
        }
        if (pick.volumeMultiple > 0) {
            parts += if (pick.volumeMaxMultiple > 0) {
                "量能${trim(pick.volumeMultiple)}~${trim(pick.volumeMaxMultiple)}倍"
            } else {
                "量能≥${trim(pick.volumeMultiple)}倍"
            }
        }
        if (pick.changeMinPct != null || pick.changeMaxPct != null) {
            val lo = pick.changeMinPct?.let(::trim) ?: "0"
            val hi = pick.changeMaxPct?.let(::trim) ?: "涨停"
            parts += "涨幅${lo}~${hi}%"
        }
        if (pick.closePosMin > 0) parts += "收盘分位≥${trim(pick.closePosMin)}"
        if (pick.ma20DistMinPct != null || pick.ma20DistMaxPct != null) {
            val min = pick.ma20DistMinPct?.let(::trim) ?: "-∞"
            val max = pick.ma20DistMaxPct?.let(::trim) ?: "+∞"
            parts += "距MA20 ${min}~${max}%"
        }
        if (pick.maxUpStreak > 0) parts += "连涨≤${pick.maxUpStreak}日"
        pick.maxRangePct?.takeIf { it > 0 }?.let { parts += "振幅≤${trim(it)}%" }
        if (pick.change5MinPct != null || pick.change5MaxPct != null) {
            val lo = pick.change5MinPct?.let(::trim) ?: "-∞"
            val hi = pick.change5MaxPct?.let(::trim) ?: "+∞"
            parts += "5日涨幅${lo}~${hi}%"
        }
        pick.indexMa20DistMinPct?.let { parts += "沪深300距MA20>${trim(it)}%" }
        pick.indexChangeMinPct?.let { parts += "沪深300当日≥${trim(it)}%" }
        return parts
    }

    /** 次日开盘买入的执行口径：高开上限 + 低开要求，两句话都来自规则对象。 */
    private fun buyText(buy: BuyRules): String {
        val base = "次日开盘买(高开>${trim(buy.maxGapPct)}%放弃)"
        val minGap = buy.minGapPct?.takeIf { it < 0.0 } ?: return base
        return "$base、低开≥${trim(-minGap)}%才买"
    }

    /** 条件筛选摘要：只列真正启用的条件，让用户一眼看出"是哪几条把票筛掉的"。 */
    private fun filterText(filter: FilterRules): String? {
        if (!filter.enabled || !filter.anyCondition) return null
        val parts = buildList {
            if (filter.minAmount > 0) add("成交额≥${trim(filter.minAmount / YI)}亿")
            if (filter.maxAmount > 0) add("成交额≤${trim(filter.maxAmount / YI)}亿")
            filter.minChangePct?.let { add("涨幅≥${trim(it)}%") }
            filter.maxChangePct?.let { add("涨幅≤${trim(it)}%") }
            if (filter.minVolRatio > 0) add("量比≥${trim(filter.minVolRatio)}")
            if (filter.maxDrawdownPct > 0) add("回撤≤${trim(filter.maxDrawdownPct)}%")
            if (filter.requireBull) add("均线多头")
            if (filter.minTurnoverRate > 0) add("换手率≥${trim(filter.minTurnoverRate)}%")
            if (filter.maxTurnoverRate > 0) add("换手率≤${trim(filter.maxTurnoverRate)}%")
            if (filter.minPe != 0.0) add("PE≥${trim(filter.minPe)}")
            if (filter.maxPe != 0.0) add("PE≤${trim(filter.maxPe)}")
            if (filter.minPb != 0.0) add("PB≥${trim(filter.minPb)}")
            if (filter.maxPb != 0.0) add("PB≤${trim(filter.maxPb)}")
        }
        return "筛选 ${parts.joinToString("/")}"
    }

    /** 打分维度权重，管理页改了这里会同步变，便于核对"改参数是否真的生效"。 */
    private fun weightText(score: ScoreRules): String = buildList {
        if (score.trendWeight > 0) add("趋势${trim(score.trendWeight)}")
        if (score.momentumWeight > 0) add("动量${trim(score.momentumWeight)}")
        if (score.volumeWeight > 0) add("量能${trim(score.volumeWeight)}")
        if (score.positionWeight > 0) add("位置${trim(score.positionWeight)}")
        if (score.breakoutWeight > 0) add("突破${trim(score.breakoutWeight)}")
        if (score.surgeWeight > 0) add("爆发${trim(score.surgeWeight)}")
    }.joinToString("/")

    private fun enabled(strategies: List<StrategyItem>, category: StrategyCategory): StrategyItem? =
        strategies.firstOrNull { it.category == category && it.enabled }

    private fun trim(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

    /** 1 亿 = 1e8 元，管理页按"亿"填成交额。 */
    private const val YI = 100_000_000.0

    /** 供失败提示使用：策略一条都没启用时提醒用户先开策略。尾盘不参与五类，不算在内。 */
    fun hasAnyEnabled(strategies: List<StrategyItem>): Boolean =
        strategies.any { it.enabled && it.category != StrategyCategory.SCORE && it.category.inCombined }

    /**
     * 转成「逐条策略」清单，交给 HintEvaluator 并行提示。
     *
     * 与 [from] 的区别：这里保留每一条启用策略，而不是每类只挑第一条；
     * 停用策略不进清单，页面上只提示真正生效的策略。尾盘战法有自己的判定清单，不在这里重复。
     */
    fun hintSpecs(strategies: List<StrategyItem>): List<RuleSpec> =
        strategies.filter { it.enabled && it.category.inCombined }.map { item ->
            RuleSpec(
                id = item.id,
                name = item.name,
                kind = when (item.category) {
                    StrategyCategory.PICK -> HintKind.PICK
                    StrategyCategory.FILTER -> HintKind.FILTER
                    StrategyCategory.SCORE -> HintKind.SCORE
                    StrategyCategory.BUY -> HintKind.BUY
                    StrategyCategory.SELL -> HintKind.SELL
                    // 尾盘已在上面按 inCombined 过滤掉，这里不会到达
                    StrategyCategory.TAIL -> HintKind.PICK
                },
                params = item.params,
            )
        }
}

/** 运行结果：一次批量分析的完整记录。 */
data class RunReport(
    val results: List<com.stockpick.domain.strategy.model.StrategyResult>,
    val analyzed: Int,
    val failed: Int,
    val failureSample: String? = null,
    /** 失败分类汇总，例如「网络 5087 · 日线不足 1」；只有一条原因时为空。 */
    val failureBreakdown: String? = null,
    val picked: Int,
    val elapsedMs: Long,
    val rulesText: String,
    val poolName: String = "",
    val heldCount: Int = 0,
    val fullPool: Boolean = false,
    /** 被条件筛选淘汰的只数（不满足成交额/量比/回撤等条件）。 */
    val filtered: Int = 0,
    /** 本次命中本地缓存的只数。 */
    val cacheHits: Int = 0,
    /** 本次走网络补抓的只数。 */
    val fetched: Int = 0,
    /** 是否「仅用缓存」模式跑的：不发请求，未覆盖的票直接计入失败。 */
    val offline: Boolean = false,
    /** 分池结论：单池时只有一条；「所有股票池」按各池绑定分别跑时，一池一条。 */
    val groups: List<RunGroup> = emptyList(),
    /** 大盘环境（沪深300 相对 MA20）；取不到指数日线时为 null，结果页不显示这一行。 */
    val regime: com.stockpick.domain.strategy.model.MarketRegime? = null,
)

/** 一次运行里某个池的小结：用了哪套策略、跑了几只、选了几只、坏了几只。 */
data class RunGroup(
    val poolName: String,
    /** 「跟随全局」或「绑定 2 条：…」。 */
    val bindingText: String,
    val analyzed: Int,
    val picked: Int,
    val failed: Int,
    val rulesText: String,
)

/** 一批待跑的池：成分、该池的有效策略、编译好的规则与逐条清单。 */
internal class PoolBatch(
    val pool: StockPool,
    val entries: List<UniverseEntry>,
    val strategies: List<StrategyItem>,
    val rules: StrategyRules,
    val specs: List<RuleSpec>,
) {
    /** 这一批里有没有个股专属策略：有才需要逐只改写规则，没有就整批共用一套。 */
    val hasScoped: Boolean = strategies.any { it.symbols.isNotEmpty() }

    /** 本批里带专属策略的代码：只有这几只需要单独编译规则（通常个位数）。 */
    val scopedSymbols: Set<String> = StrategyScope.scopedSymbols(strategies)

    /** 某只股票实际生效的策略：专属替换同类全局，其余不变。 */
    fun strategiesFor(symbol: String): List<StrategyItem> =
        if (symbol in scopedSymbols) StrategyRulesBuilder.forSymbol(strategies, symbol) else strategies

    /** 某只股票实际生效的规则。 */
    fun rulesFor(symbol: String): StrategyRules =
        if (symbol in scopedSymbols) StrategyRulesBuilder.from(strategiesFor(symbol)) else rules

    /** 某只股票的逐条提示清单。 */
    fun specsFor(symbol: String): List<RuleSpec> =
        if (symbol in scopedSymbols) StrategyRulesBuilder.hintSpecs(strategiesFor(symbol)) else specs

    /** 这一批跑完后的分池小结。 */
    fun reportOf(part: List<StrategyResult>): RunGroup = RunGroup(
        poolName = pool.name,
        bindingText = StrategyRulesBuilder.bindingText(strategies, pool),
        analyzed = entries.size,
        picked = part.count { it.passed },
        failed = entries.size - part.size,
        rulesText = StrategyRulesBuilder.describe(rules) + if (hasScoped) " · 含个股专属" else "",
    )
}

/** 空结果/空池时的统一失败封装。 */
internal fun emptyPoolFailure(): Outcome<Nothing> =
    Outcome.Failure(com.stockpick.core.common.AppError.InvalidConfig("pool", "股票池为空或成分未就绪"))

