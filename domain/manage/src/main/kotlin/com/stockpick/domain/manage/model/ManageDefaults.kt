package com.stockpick.domain.manage.model

/** 出厂默认：两个内置股票池 + 四类策略各一条示例，用户可改可停用但内置池不可删。 */
object ManageDefaults {
    const val POOL_ALL_A = "pool-all-a"
    const val POOL_SZSE = "pool-szse"

    const val STRATEGY_PICK_MA = "stg-pick-ma"
    const val STRATEGY_SCORE_FACTOR = "stg-score-factor"
    const val STRATEGY_BUY_PULLBACK = "stg-buy-pullback"
    const val STRATEGY_SELL_STOP = "stg-sell-stop"

    fun pools(): List<StockPool> = listOf(
        StockPool(id = POOL_ALL_A, name = "A股", kind = PoolKind.ALL_A, builtIn = true),
        StockPool(id = POOL_SZSE, name = "深证交易所上市股票", kind = PoolKind.SZ_ONLY, builtIn = true),
    )

    fun strategies(): List<StrategyItem> = listOf(
        StrategyItem(
            id = STRATEGY_PICK_MA,
            category = StrategyCategory.PICK,
            name = "均线突破",
            params = mapOf("周期" to "20", "突破幅度" to "3%"),
            builtIn = true,
        ),
        StrategyItem(
            id = STRATEGY_SCORE_FACTOR,
            category = StrategyCategory.SCORE,
            name = "四因子加权",
            params = mapOf("成功率" to "40", "延迟" to "37", "新鲜度" to "13", "稳定性" to "10"),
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

    /**
     * 补齐内置项：只补缺失的 id，已存在的内置项以用户配置为准。
     * 早前实现是「默认项 + 非内置项」，会把用户对内置策略的停用、改参覆盖回默认，已修正。
     */
    fun merge(snapshot: ManageSnapshot): ManageSnapshot {
        val missingPools = pools().filter { def -> snapshot.pools.none { it.id == def.id } }
        val missingStrategies = strategies().filter { def -> snapshot.strategies.none { it.id == def.id } }
        return snapshot.copy(
            pools = snapshot.pools + missingPools,
            strategies = snapshot.strategies + missingStrategies,
        )
    }

    /** 最后兜底：保证内存态的默认池顺序稳定，排序后 UI 不会跳。 */
    fun ordered(snapshot: ManageSnapshot): ManageSnapshot = snapshot.copy(
        pools = snapshot.pools.sortedWith(compareByDescending<StockPool> { it.builtIn }.thenBy { it.id }),
        strategies = snapshot.strategies.sortedWith(
            compareBy<StrategyItem> { it.category.ordinal }.thenByDescending { it.builtIn }.thenBy { it.id },
        ),
    )
}


