package com.stockpick.domain.manage.model

/** 股票池候选项：代码 + 名称 + 可选行情档案（价格、总市值、行业）。 */
data class PoolCandidate(
    val symbol: String,
    val name: String,
    val price: Double? = null,
    /** 总市值（亿元）；东财原始值单位是元，进到这里前已折算。 */
    val marketCapYi: Double? = null,
    val industry: String = "",
) {
    /** 六位数字代码，用于关键词按代码模糊匹配。 */
    val digits: String get() = symbol.takeWhile(Char::isDigit)
}

/**
 * 股票池添加条件：关键词（名称/代码）+ 价格区间 + 总市值区间 + 行业关键词。
 * 与条件筛选策略不同，这里的条件只影响「往池子里加哪些股票」，不参与打分与入选判定。
 */
data class PoolFilter(
    val keyword: String = "",
    val minPrice: Double? = null,
    val maxPrice: Double? = null,
    val minCapYi: Double? = null,
    val maxCapYi: Double? = null,
    val industry: String = "",
) {
    /** 是否设置了除关键词以外的条件（需要行情档案才能判）。 */
    val hasCondition: Boolean
        get() = minPrice != null || maxPrice != null || minCapYi != null || maxCapYi != null || industry.isNotBlank()

    val isEmpty: Boolean get() = keyword.isBlank() && !hasCondition
}

/** 纯函数过滤器：排序、截断与条件判定都在这里，UI 只负责收集条件。 */
object PoolFilterEngine {
    /** 单次最多返回多少行，避免一次性渲染几千行拖死列表。 */
    const val MAX_RESULT = 200

    fun apply(
        candidates: List<PoolCandidate>,
        filter: PoolFilter,
        limit: Int = MAX_RESULT,
    ): List<PoolCandidate> = candidates
        .asSequence()
        .filter { matches(it, filter) }
        .sortedWith(compareByDescending<PoolCandidate> { it.marketCapYi ?: -1.0 }.thenBy { it.symbol })
        .take(limit)
        .toList()

    /** 条件判定：关键词命中 ∧ 每个已填条件都满足；缺数据的项在设置条件后被剔除。 */
    fun matches(candidate: PoolCandidate, filter: PoolFilter): Boolean {
        if (!matchesKeyword(candidate, filter.keyword)) return false
        if (!inRange(candidate.price, filter.minPrice, filter.maxPrice)) return false
        if (!inRange(candidate.marketCapYi, filter.minCapYi, filter.maxCapYi)) return false
        if (filter.industry.isNotBlank() && !candidate.industry.contains(filter.industry.trim(), ignoreCase = true)) {
            return false
        }
        return true
    }

    /** 全数字关键词按代码前缀/包含匹配，其余按名称包含匹配（中英文都不区分大小写）。 */
    private fun matchesKeyword(candidate: PoolCandidate, keyword: String): Boolean {
        val text = keyword.trim()
        if (text.isEmpty()) return true
        val digitsOnly = text.all(Char::isDigit)
        return if (digitsOnly) candidate.digits.contains(text) else candidate.name.contains(text, ignoreCase = true)
    }

    private fun inRange(value: Double?, min: Double?, max: Double?): Boolean {
        if (min == null && max == null) return true
        if (value == null) return false
        if (min != null && value < min) return false
        if (max != null && value > max) return false
        return true
    }
}
