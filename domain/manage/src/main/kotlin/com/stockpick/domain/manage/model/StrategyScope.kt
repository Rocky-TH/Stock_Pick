package com.stockpick.domain.manage.model

/**
 * 个股专属策略的解析规则（M35：「不同股票支持单独的策略/参数」）。
 *
 * 一条策略的 [StrategyItem.symbols] 非空，就只对这几只股票生效。落到运行时的口径是
 * **替换**而不是叠加：
 *
 * - 某类别里出现了针对本股的专属策略 → 该股只用专属那条，同类的全局/池绑定策略对它让位；
 * - 没有专属策略的股票完全不受影响，照旧用全局/池绑定的那套。
 *
 * 为什么不是叠加：两条选股规则同时生效等于把所有条件取交集，越加越紧，
 * 用户精心调过的「这只票的专属阈值」会被另一条全局规则悄悄改掉，页面上也解释不清。
 *
 * 为什么放在 domain：这是纯数据规则，运行器与单测都应该能用同一份实现，
 * 不能只写在 App 层（App 层没有单测源集，写在那里等于没有测试）。
 */
object StrategyScope {
    /** 带专属适用范围的代码清单：运行器据此判断「哪些票需要单独编译规则」。 */
    fun scopedSymbols(strategies: List<StrategyItem>): Set<String> =
        strategies.filter { it.symbols.isNotEmpty() }.flatMap { it.symbols }.toSet()

    /** 这只票有没有专属策略（结果页据此提示「含个股专属」）。 */
    fun hasScoped(strategies: List<StrategyItem>, symbol: String): Boolean =
        strategies.any { symbol in it.symbols }

    /**
     * 某只股票实际生效的策略清单。
     *
     * 顺序按类别稳定（保留原列表顺序），便于「改一次参数、重跑一次」的前后对比；
     * 专属条目本身若在启用状态，也会被原样带进来（停用的照旧不生效）。
     */
    fun forSymbol(strategies: List<StrategyItem>, symbol: String): List<StrategyItem> {
        val scoped = strategies.filter { symbol in it.symbols }
        if (scoped.isEmpty()) return strategies
        val takenCategories = scoped.map { it.category }.toSet()
        val others = strategies.filterNot { it.category in takenCategories && symbol !in it.symbols }
        return (others + scoped).distinctBy { it.id }
    }

    /**
     * 说明文字：卡片与详情页共用。
     *
     * 空范围返回空串（普通策略不多占一行），非空返回「适用 002281.SZ」这种短句。
     */
    fun scopeText(item: StrategyItem): String =
        if (item.symbols.isEmpty()) "" else "适用 ${item.symbols.joinToString("、")}"
}
