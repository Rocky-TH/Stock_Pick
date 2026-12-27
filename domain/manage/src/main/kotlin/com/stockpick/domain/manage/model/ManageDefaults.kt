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

    /** M13 新增：1~4 日短线（T+1 快打）的卖出模板，默认停用，由用户按需切换。 */
    const val STRATEGY_SELL_SCALP = "stg-sell-scalp"

    /**
     * M27 新增：尾盘战法的策略条目 id。
     *
     * 它不是一条「盘中策略」，只用来表达两件事：尾盘战法是否启用（[StrategyItem.enabled]），
     * 以及哪些股票池绑定了它（写进 [StockPool.strategyIds]）。参数与定时仍存在 tail-config.json，
     * 因此这条目的 params 永远为空，`StrategyParamSchema` 也不给它出输入框。
     */
    const val STRATEGY_TAIL = "stg-tail"

    /**
     * 放量突破的出厂参数（M13 归因后重标）：
     * 60 日新高、量能 3~6 倍、涨幅 3~7%、收盘在上 50%、收盘距 20 日线 6~15%、连涨不超过 4 天。
     *
     * 29 个月样本里，亏单的平均连涨天数是 4.4、赢单是 3.4——连涨 5 天以上再追，
     * 接的是最后一棒，所以加一条「连涨上限」。
     */
    val BREAKOUT_PICK_PARAMS: Map<String, String> = linkedMapOf(
        "突破天数" to "60",
        "突破幅度" to "0.5%",
        "量能倍数" to "3.0",
        "量能上限" to "6.0",
        "涨幅下限" to "3",
        "涨幅上限" to "7",
        "收盘分位" to "0.5",
        "距MA20下限" to "6",
        "距MA20上限" to "15",
        "连涨上限" to "4",
    )

    /**
     * 突破买入的执行口径：信号次日开盘买；开盘高于信号日收盘（追高 > 0%）放弃，
     * 且必须低开 1% 以上才买——数据上「等到跌一点再接」比「无条件开盘买」胜率高 10 个点。
     */
    val BREAKOUT_BUY_PARAMS: Map<String, String> = linkedMapOf(
        "方式" to "次日开盘",
        "最大高开" to "0%",
        "低开幅度" to "-1%",
    )

    /**
     * 短线快打（M12 扩窗重标）：止盈 5.5%（扣费后 +5.25%）、收盘跌破 6% 才止损、最多持有 30 日。
     * 实测 149 笔里 72% 能拿到 ≥5%、平均每笔 +1.6%；破线离场反而把赢家砍在半路，已关闭。
     * 持有上限从 20 日放到 30 日：到期强平那部分本身就是亏的，放宽后 71.8%（20 日 69.1%）。
     */
    val QUICK_SELL_PARAMS: Map<String, String> = linkedMapOf(
        "止盈" to "+5.5%",
        "止损" to "-6%",
        "持仓天数" to "30",
        "跌破均线" to "0",
    )

    /**
     * 1~4 日短线（T+1 快打，M13 新增模板，默认停用）：止盈 2.5%、止损 3%、最多持有 4 日。
     *
     * 同一套选股 + 低开 1% 的进场上，48 笔里 77.1% 是赚的、平均每笔 +0.71%，
     * 平均持有 0.6 日（多数在进场当天就摸到 +2.5%）。想要单笔更厚可以换 4/4/4
     * （70.8% 胜率、+1.39%），但那是「少赢几次、每次多赢」，与「尽量每次都赚」是两个方向。
     */
    val SCALP_SELL_PARAMS: Map<String, String> = linkedMapOf(
        "止盈" to "+2.5%",
        "止损" to "-3%",
        "持仓天数" to "4",
        "跌破均线" to "0",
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
        StrategyItem(
            id = STRATEGY_SELL_SCALP,
            category = StrategyCategory.SELL,
            name = "1~4日短线",
            params = SCALP_SELL_PARAMS,
            enabled = false,
            builtIn = true,
        ),
        // 尾盘战法作为「独立战法」条目：不参与五类合并，参数存在 tail-config.json，
        // 这里只承担两件事——总启用开关，以及被股票池 strategyIds 绑定的身份。
        StrategyItem(
            id = STRATEGY_TAIL,
            category = StrategyCategory.TAIL,
            name = "尾盘战法",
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
            strategies = supersedeLegacy(
                (snapshot.strategies + missingStrategies).map(::migrateScore).map(::migrateM11Presets),
            ),
        )
    }

    /**
     * M11 的出厂参数升级到 M12 扩窗重标版：只在用户**没改过**参数时替换。
     *
     * 上次的默认值是 M10/M11 定的（10 日新高、2 倍量、3 日快打），换到新标定后
     * 同一个策略名下的口径必须跟着变，否则界面上写着一套、回测报告又是另一套。
     * M12 中途还发过一版「持有 20 日」的预设，也一并当成旧值升级到 30 日。
     */
    private fun migrateM11Presets(item: StrategyItem): StrategyItem {
        val legacy = LEGACY_PRESET_PARAMS[item.id] ?: return item
        if (legacy.none { it == item.params }) return item
        return item.copy(params = FACTORY_PARAMS[item.id] ?: item.params)
    }

    /** M10/M11/M12 出厂参数留档，只用于识别「用户没动过」。 */
    private val LEGACY_PRESET_PARAMS: Map<String, List<Map<String, String>>> = mapOf(
        STRATEGY_PICK_BREAKOUT to listOf(
            linkedMapOf(
                "突破天数" to "60",
                "突破幅度" to "0.5%",
                "量能倍数" to "3.0",
                "量能上限" to "6.0",
                "涨幅下限" to "3",
                "涨幅上限" to "7",
                "收盘分位" to "0.5",
                "距MA20下限" to "6",
                "距MA20上限" to "15",
            ),
            linkedMapOf(
                "突破天数" to "10",
                "突破幅度" to "0.5%",
                "量能倍数" to "2.0",
                "涨幅下限" to "2",
                "涨幅上限" to "9.5",
                "收盘分位" to "0.85",
            ),
        ),
        STRATEGY_BUY_BREAKOUT to listOf(
            linkedMapOf(
                "方式" to "次日开盘",
                "最大高开" to "0%",
            ),
            linkedMapOf(
                "方式" to "次日开盘",
                "最大高开" to "5%",
            ),
        ),
        STRATEGY_SELL_QUICK to listOf(
            linkedMapOf(
                "止盈" to "+5.5%",
                "止损" to "-8%",
                "持仓天数" to "3",
                "跌破均线" to "5",
            ),
            linkedMapOf(
                "止盈" to "+5.5%",
                "止损" to "-6%",
                "持仓天数" to "20",
                "跌破均线" to "0",
            ),
        ),
    )

    private val FACTORY_PARAMS: Map<String, Map<String, String>> = mapOf(
        STRATEGY_PICK_BREAKOUT to BREAKOUT_PICK_PARAMS,
        STRATEGY_BUY_BREAKOUT to BREAKOUT_BUY_PARAMS,
        STRATEGY_SELL_QUICK to QUICK_SELL_PARAMS,
    )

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


