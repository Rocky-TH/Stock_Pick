package com.stockpick.domain.manage.model

/**
 * 出厂默认：不再预置「A股」「深交所」两个只读范围池（M7 起由用户自建股票池，
 * 添加股票时用名称/代码搜索 + 价格/市值/行业条件筛选），策略保持五类各一条示例。
 */
object ManageDefaults {
    /** 旧版内置池 id：加载旧档时直接丢弃，避免合并逻辑再把它们补回来。 */
    val LEGACY_POOL_IDS = setOf("pool-all-a", "pool-szse")

    const val STRATEGY_PICK_MA = "stg-pick-ma"
    const val STRATEGY_FILTER_BASIC = "stg-filter-basic"
    const val STRATEGY_SCORE_FACTOR = "stg-score-factor"
    const val STRATEGY_BUY_PULLBACK = "stg-buy-pullback"
    const val STRATEGY_SELL_STOP = "stg-sell-stop"

    /** M10 热门短线四件套：放量突破 / 突破买入 / 短线快打 / 突破强度。 */
    const val STRATEGY_PICK_BREAKOUT = "stg-pick-breakout"
    const val STRATEGY_BUY_BREAKOUT = "stg-buy-breakout"
    const val STRATEGY_SELL_QUICK = "stg-sell-quick"
    const val STRATEGY_SCORE_BREAKOUT = "stg-score-breakout"

    /** 放量突破的出厂参数：10 日新高、量能 2 倍、涨幅 2~9.5%、收盘在上 15%。 */
    val BREAKOUT_PICK_PARAMS: Map<String, String> = linkedMapOf(
        "突破天数" to "10",
        "突破幅度" to "0.5%",
        "量能倍数" to "2.0",
        "涨幅下限" to "2",
        "涨幅上限" to "9.5",
        "收盘分位" to "0.85",
    )

    /** 突破买入的执行口径：信号次日开盘买，高开超过 5% 放弃。 */
    val BREAKOUT_BUY_PARAMS: Map<String, String> = linkedMapOf(
        "方式" to "次日开盘",
        "最大高开" to "5%",
    )

    /**
     * 短线快打：止盈 5.5%（扣费后 +5.25%）、最多持有 3 日、跌破 5 日线先离场、8% 硬止损兜底。
     * 止损放宽是为了不被日内插针扫掉——真正控亏的是「破 5 日线」，11 月实测该口径平均亏损约 -3.5%。
     */
    val QUICK_SELL_PARAMS: Map<String, String> = linkedMapOf(
        "止盈" to "+5.5%",
        "止损" to "-8%",
        "持仓天数" to "3",
        "跌破均线" to "5",
    )

    /** 突破强度打分：突破 30 / 量能爆发 35 / 动量 20 / 位置 15。 */
    val BREAKOUT_SCORE_PARAMS: Map<String, String> = linkedMapOf(
        "突破" to "30",
        "量能爆发" to "35",
        "动量" to "20",
        "位置" to "15",
        "趋势" to "0",
        "量能" to "0",
    )

    /** 出厂没有内置池：股票池全部由用户自建。 */
    fun pools(): List<StockPool> = emptyList()

    @Suppress("LongMethod") // 出厂清单就该一眼看全，拆成四个函数反而看不出启用/停用的搭配
    fun strategies(): List<StrategyItem> = listOf(
        StrategyItem(
            id = STRATEGY_PICK_MA,
            category = StrategyCategory.PICK,
            name = "均线突破",
            params = mapOf("周期" to "20", "突破幅度" to "3%"),
            enabled = false,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_PICK_BREAKOUT,
            category = StrategyCategory.PICK,
            name = "放量突破",
            params = BREAKOUT_PICK_PARAMS,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_FILTER_BASIC,
            category = StrategyCategory.FILTER,
            name = "成交额与量能",
            params = FILTER_PARAMS,
            enabled = false,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_SCORE_FACTOR,
            category = StrategyCategory.SCORE,
            name = "四因子加权",
            params = SCORE_WEIGHTS,
            enabled = false,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_SCORE_BREAKOUT,
            category = StrategyCategory.SCORE,
            name = "突破强度",
            params = BREAKOUT_SCORE_PARAMS,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_BUY_PULLBACK,
            category = StrategyCategory.BUY,
            name = "回踩买入",
            params = mapOf("回踩幅度" to "-3%", "单笔仓位" to "20%"),
            enabled = false,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_BUY_BREAKOUT,
            category = StrategyCategory.BUY,
            name = "突破买入",
            params = BREAKOUT_BUY_PARAMS,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_SELL_STOP,
            category = StrategyCategory.SELL,
            name = "止损止盈",
            params = mapOf("止损" to "-8%", "止盈" to "+15%"),
            enabled = false,
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_SELL_QUICK,
            category = StrategyCategory.SELL,
            name = "短线快打",
            params = QUICK_SELL_PARAMS,
            builtIn = true,
        ),
    )

    fun snapshot(): ManageSnapshot = ManageSnapshot(pools = pools(), strategies = strategies())

    /** 条件筛选的出厂参数：成交额 ≥ 1 亿、量比 ≥ 1.0；其余条件留 0（不启用）。 */
    val FILTER_PARAMS: Map<String, String> = linkedMapOf(
        "成交额下限(亿)" to "1",
        "量比下限" to "1.0",
    )

    /** 个股四因子权重（与管理页「四因子加权」一一对应，改这里会同步改默认值）。 */    val SCORE_WEIGHTS: Map<String, String> = linkedMapOf(
        "趋势" to "35",
        "动量" to "25",
        "量能" to "20",
        "位置" to "20",
    )

    /**
     * 补齐内置项：只补缺失的 id，已存在的内置项以用户配置为准。
     * 早前实现是「默认项 + 非内置项」，会把用户对内置策略的停用、改参覆盖回默认，已修正。
     * 股票池只保留用户自建池：旧档里的两个只读范围池在这里一次性清掉。
     */
    fun merge(snapshot: ManageSnapshot): ManageSnapshot {
        val keptPools = snapshot.pools.filter { it.kind == PoolKind.CUSTOM && it.id !in LEGACY_POOL_IDS }
        val missingPools = pools().filter { def -> keptPools.none { it.id == def.id } }
        val missingStrategies = strategies().filter { def -> snapshot.strategies.none { it.id == def.id } }
        return snapshot.copy(
            pools = keptPools + missingPools,
            strategies = supersedeLegacy((snapshot.strategies + missingStrategies).map(::migrateScore)),
        )
    }

    /**
     * M10 起短线四件套成为出厂启用项，这里处理老档里四条旧策略的去留：
     *
     * - 旧策略**没改过参数**且开着 → 让位：停用旧的，由新的接管；
     * - 旧策略**改过参数**且开着 → 用户的选择优先：旧的原样保留，同类新预设置为停用。
     *
     * 两种情况都保证一个类别只有一条启用，免得引擎按 id 排序「取第一条」时把用户改过的规则悄悄忽略掉。
     */
    private fun supersedeLegacy(strategies: List<StrategyItem>): List<StrategyItem> {
        val factory = strategies().associateBy { it.id }
        val untouched = mutableSetOf<String>()
        val editedCategories = mutableSetOf<StrategyCategory>()
        for (id in LEGACY_SUPERSEDED_IDS) {
            val item = strategies.firstOrNull { it.id == id } ?: continue
            if (!item.enabled) continue
            if (item.params == factory[id]?.params) untouched += id else editedCategories += item.category
        }
        if (untouched.isEmpty() && editedCategories.isEmpty()) return strategies
        return strategies.map { item ->
            when {
                item.id in untouched -> item.copy(enabled = false)
                item.category in editedCategories && item.id !in LEGACY_SUPERSEDED_IDS -> item.copy(enabled = false)
                else -> item
            }
        }
    }

    /** 参数没被用户改过的旧策略，在 M10 里让位给短线四件套。 */
    private val LEGACY_SUPERSEDED_IDS = setOf(
        STRATEGY_PICK_MA,
        STRATEGY_BUY_PULLBACK,
        STRATEGY_SELL_STOP,
        STRATEGY_SCORE_FACTOR,
    )

    /**
     * 旧版「四因子加权」的键是数据源质量权重（成功率/延迟/新鲜度/稳定性），
     * 与个股打分无关；发现这种旧档就换成真正的四因子权重，避免管理页显示一套、引擎用另一套。
     */
    private fun migrateScore(item: StrategyItem): StrategyItem {
        if (item.id != STRATEGY_SCORE_FACTOR) return item
        if (item.params.keys.any { it in SCORE_WEIGHTS.keys }) return item
        return item.copy(params = SCORE_WEIGHTS)
    }

    /** 股票池保持创建顺序（不再按 builtIn 排序，内置池已取消）；策略按类别排。 */
    fun ordered(snapshot: ManageSnapshot): ManageSnapshot = snapshot.copy(
        pools = snapshot.pools,
        strategies = snapshot.strategies.sortedWith(
            compareBy<StrategyItem> { it.category.ordinal }.thenByDescending { it.builtIn }.thenBy { it.id },
        ),
    )
}


