package com.stockpick.data.market.codec

/** 交易所市场，只用于代码归一，不参与业务判断。 */
enum class Market(val suffix: String, val tencentPrefix: String, val eastmoneyId: String) {
    SH("SH", "sh", "1"),
    SZ("SZ", "sz", "0"),
    BJ("BJ", "bj", "0"),
}

/** 归一后的标的引用：领域层只见 `600519.SH`。 */
data class SymbolRef(val code: String, val market: Market) {
    val canonical: String get() = "$code.${market.suffix}"
}

/**
 * 平台编码归一。所有平台差异（sh600519 / 1.600519 / 600519.SH）
 * 只在这里转换，解析器与业务代码只用 [SymbolRef]。
 */
object CodeCodec {
    private val CANONICAL = Regex("^(\\d{6})\\.(SH|SZ|BJ)$")
    private val PREFIXED = Regex("^(sh|sz|bj)(\\d{6})$")

    /** `600519.SH` → SymbolRef；非法输入抛 IllegalArgumentException。 */
    fun parse(canonical: String): SymbolRef {
        val match = CANONICAL.matchEntire(canonical.trim().uppercase())
            ?: throw IllegalArgumentException("invalid canonical code: $canonical")
        return SymbolRef(match.groupValues[1], Market.valueOf(match.groupValues[2]))
    }

    /** `sh600519` / `1.600519` 这类平台格式 → SymbolRef。 */
    fun parsePlatform(raw: String): SymbolRef {
        val text = raw.trim()
        PREFIXED.matchEntire(text.lowercase())?.let { match ->
            return SymbolRef(match.groupValues[2], marketOfPrefix(match.groupValues[1]))
        }
        val secId = text.split('.').takeIf { it.size == 2 && it[0].length == 1 }
            ?: throw IllegalArgumentException("invalid platform code: $raw")
        return SymbolRef(secId[1], if (secId[0] == "1") Market.SH else marketOfCode(secId[1]))
    }

    fun toTencent(ref: SymbolRef): String = ref.market.tencentPrefix + ref.code

    fun toSina(ref: SymbolRef): String = toTencent(ref)

    fun toEastmoney(ref: SymbolRef): String = "${ref.market.eastmoneyId}.${ref.code}"

    /** 雪球用 `SH600519` 这种大写前缀。 */
    fun toXueqiu(ref: SymbolRef): String = ref.market.suffix + ref.code

    /** 6/9 开头沪市，0/2/3 深市，4/8 北交所；用于缺市场字段的平台（如东财、腾讯裸码）。 */
    fun marketOfCode(code: String): Market = when (code.first()) {
        '6', '9' -> Market.SH
        '4', '8' -> Market.BJ
        else -> Market.SZ
    }

    fun canonicalOf(code: String): String = "$code.${marketOfCode(code).suffix}"

    private fun marketOfPrefix(prefix: String): Market = when (prefix) {
        "sh" -> Market.SH
        "bj" -> Market.BJ
        else -> Market.SZ
    }
}
