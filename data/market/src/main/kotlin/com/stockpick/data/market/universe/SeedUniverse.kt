package com.stockpick.data.market.universe

import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 出厂清单种子：随 APK 打包一份代码表快照（`assets/universe_seed.json`）。
 *
 * 存在的理由：2026-12 实测东财 `clist` 会直接断流、新浪清单在部分网络下返回空数组，
 * 若两个在线清单都拿不到，用户连"搜索添加"都用不了。种子只保证「能按代码/名称搜到」，
 * 价格、市值、行业仍由档案层在线补抓，缺失时该行显示"—"。
 */
object SeedUniverse {
    fun parse(text: String): List<UniverseEntry> {
        // 有的编辑器/生成脚本会给文本加 BOM，先剥掉再反序列化
        val clean = text.trimStart('\uFEFF')
        val array = runCatching { Json.parseToJsonElement(clean) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val symbol = (obj["s"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (!isCanonical(symbol)) return@mapNotNull null
            UniverseEntry(symbol, (obj["n"] as? JsonPrimitive)?.content.orEmpty())
        }
    }

    fun scopeOf(entries: List<UniverseEntry>, scope: UniverseScope): List<UniverseEntry> = when (scope) {
        UniverseScope.ALL_A -> entries
        UniverseScope.SZSE -> entries.filter { it.symbol.endsWith(".SZ") }
    }

    private fun isCanonical(symbol: String): Boolean =
        symbol.length == SYMBOL_LENGTH &&
            symbol.substring(CODE_LENGTH) in SUFFIXES &&
            symbol.take(CODE_LENGTH).all(Char::isDigit)

    private const val CODE_LENGTH = 6
    private const val SYMBOL_LENGTH = 9
    private val SUFFIXES = setOf(".SH", ".SZ")
    private val Json = Json { ignoreUnknownKeys = true }
}
