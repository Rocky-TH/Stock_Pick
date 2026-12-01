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

    /** 出厂没有内置池：股票池全部由用户自建。 */
    fun pools(): List<StockPool> = emptyList()

    fun strategies(): List<StrategyItem> = listOf(
        StrategyItem(
            id = STRATEGY_PICK_MA,
            category = StrategyCategory.PICK,
            name = "均线突破",
            params = mapOf("周期" to "20", "突破幅度" to "3%"),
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
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_BUY_PULLBACK,
            category = StrategyCategory.BUY,
            name = "回踩买入",
            params = mapOf("回踩幅度" to "-3%", "单笔仓位" to "20%"),
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_SELL_STOP,
            category = StrategyCategory.SELL,
            name = "止损止盈",
            params = mapOf("止损" to "-8%", "止盈" to "+15%"),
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
            strategies = (snapshot.strategies + missingStrategies).map(::migrateScore),
        )
    }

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


