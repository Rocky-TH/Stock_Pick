package com.stockpick.domain.manage.codec

/**
 * 股票代码归一：用户可能输入 `600519`、`sh600519`、`600519.SH`、`sz000001`。
 * 规则按交易所号段推断，不猜业务，非法输入返回 null 由调用方汇总报错。
 */
object SymbolRules {
    private const val CODE_LENGTH = 6
    private const val PREFIXED_LENGTH = 8
    private const val SUFFIXED_LENGTH = 9
    private const val SUFFIX_SEPARATOR = '.'
    private const val SUFFIX_START = CODE_LENGTH + 1
    private const val PREFIX_LENGTH = 2

    private val SEPARATORS = Regex("[,\uFF0C;；\\s]+")

    fun normalize(raw: String): String? {
        val text = raw.trim().uppercase()
        if (text.isEmpty()) return null
        val digits = extractDigits(text) ?: return null
        val suffix = exchangeOf(digits) ?: return null
        val declared = declaredSuffix(text)
        if (declared != null && declared != suffix) return null
        return "$digits$SUFFIX_SEPARATOR$suffix"
    }

    /** 批量归一：分隔符兼容中英文逗号、分号、空白，去重后按输入顺序返回。 */
    fun normalizeAll(raw: String): List<String> = raw.split(SEPARATORS)
        .mapNotNull { normalize(it) }
        .distinct()

    private fun extractDigits(text: String): String? = when {
        text.length == CODE_LENGTH -> text.takeIf { it.isDigits() }
        text.length == PREFIXED_LENGTH && text.take(PREFIX_LENGTH) in PREFIXES ->
            text.drop(PREFIX_LENGTH).takeIf { it.isDigits() }
        text.length == SUFFIXED_LENGTH && text[CODE_LENGTH] == SUFFIX_SEPARATOR ->
            text.take(CODE_LENGTH).takeIf { it.isDigits() }
        else -> null
    }

    private fun declaredSuffix(text: String): String? =
        if (text.length == SUFFIXED_LENGTH && text[CODE_LENGTH] == SUFFIX_SEPARATOR) {
            text.substring(SUFFIX_START)
        } else {
            null
        }

    private fun exchangeOf(digits: String): String? = when (digits.first()) {
        '6', '9' -> "SH"
        '0', '2', '3' -> "SZ"
        '4', '8' -> "BJ"
        else -> null
    }

    private fun String.isDigits(): Boolean = all { it in '0'..'9' }

    private val PREFIXES = setOf("SH", "SZ", "BJ")
}
