package com.stockpick.domain.manage.model

/** 股票池候选项：代码 + 名称 + 可选行情档案（价格、总市值、行业）。 */
data class PoolCandidate(
    val symbol: String,
    val name: String,
    val price: Double? = null,
    /** 总市值（亿元）；东财原始值单位是元，进到这里前已折算。 */
    val marketCapYi: Double? = null,
    val industry: String = "",
    /** 是否是联网检索到的结果（本地清单里没有）：界面据此标一行「在线」。 */
    val remote: Boolean = false,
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
    /**
     * 单次最多返回多少行：早期是 200，用户要批量建池（一次进几百只）时不够用，
     * 提到 1000；列表是 LazyColumn，只渲染可见行，不会因为行数多而卡。
     */
    const val MAX_RESULT = 1000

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

    /** 关键词是否命中：只判关键词，不看价格/市值/行业（用于判断"是不是被条件筛掉了"）。 */
    fun matchesKeyword(candidate: PoolCandidate, keyword: String): Boolean {
        val text = normalize(keyword)
        if (text.isEmpty()) return true
        if (looksLikeCode(text)) return matchesCode(candidate, text)
        return cleanName(candidate.name).contains(text) || candidate.name.contains(text, ignoreCase = true)
    }

    private fun normalize(keyword: String): String =
        keyword.replace(" ", "").replace("　", "").trim().uppercase()

    /** 代码形态：数字，或带市场前后缀（002281 / 002281.SZ / SZ002281）。 */
    private fun looksLikeCode(text: String): Boolean {
        val digits = text.count(Char::isDigit)
        if (digits < MIN_CODE_DIGITS) return false
        return text.all { it.isDigit() || it in CODE_MARKERS }
    }

    private fun matchesCode(candidate: PoolCandidate, text: String): Boolean {
        val digits = text.filter(Char::isDigit)
        return candidate.digits.contains(digits) || normalize(candidate.symbol).contains(text)
    }

    /**
     * 名称比对前先去掉行情软件加的前缀（XD/XR/DR/ST、加星 ST、N/C/U/W）与空格。
     *
     * 「光迅科技」这类正常名字不受影响；除权除息当天东财返回的是「XD贵州茅」，
     * 不去前缀就搜"贵州茅台"搜不到——这正是用户反馈过的那类"搜不到"。
     */
    private fun cleanName(name: String): String {
        var text = normalize(name)
        var changed = true
        while (changed && text.isNotEmpty()) {
            changed = false
            for (prefix in NAME_PREFIXES) {
                if (text.length > prefix.length && text.startsWith(prefix)) {
                    text = text.removePrefix(prefix)
                    changed = true
                }
            }
        }
        return text
    }

    private fun inRange(value: Double?, min: Double?, max: Double?): Boolean {
        if (min == null && max == null) return true
        if (value == null) return false
        if (min != null && value < min) return false
        if (max != null && value > max) return false
        return true
    }

    private const val CODE_MARKERS = ".-SZHJ"

    /** 至少 3 位数字才当成代码，否则「N」「C」这类单个字母会被误判成代码形态。 */
    private const val MIN_CODE_DIGITS = 3

    /** 长前缀在前，避免「*ST」被「ST」截成「*」。 */
    private val NAME_PREFIXES = listOf("*ST", "XD", "XR", "DR", "ST", "N", "C", "U", "W")
}
