package com.stockpick.data.market.adapter.custom

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.data.market.codec.SymbolRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * 通用 JSON 行情解析：不要求用户写解析规则，按常见字段别名自动识别。
 *
 * 支持三种常见形状：
 * 1. 顶层数组：`[{"symbol":"SH600519","price":1470.1}]`
 * 2. 数组挂在对象里：`{"data":{"diff":[{...}]}}`、`{"data":{"items":[...]}}`
 * 3. 以代码为键的映射：`{"data":{"600519.SH":{"price":...}}}`
 *
 * 必填只有"代码 + 最新价"，其余字段缺失时按 0 填充，避免因次要字段缺失整批丢弃。
 */
object JsonAliasParser {
    private val CODE_KEYS = listOf("code", "symbol", "ts_code", "f12", "secu_code", "instrument")
    private val PRICE_KEYS = listOf("price", "last", "current", "latest", "close", "now", "lastprice", "f2", "trade")
    private val PREV_KEYS = listOf("prevclose", "preclose", "prev_close", "last_close", "yclose", "f18")
    private val OPEN_KEYS = listOf("open", "todayopen", "f17")
    private val HIGH_KEYS = listOf("high", "f15")
    private val LOW_KEYS = listOf("low", "f16")
    private val VOLUME_KEYS = listOf("volume", "vol", "f5")
    private val TURNOVER_KEYS = listOf("amount", "turnover", "f6")
    private val TIME_KEYS = listOf("timestamp", "time", "ts")

    private const val SEARCH_DEPTH = 3
    private const val CODE_LENGTH = 6
    private val CODE_LIKE = Regex("^(sh|sz|bj)?\\d{6}([.](SH|SZ|BJ))?$", RegexOption.IGNORE_CASE)

    fun parse(body: String, expected: List<SymbolRef>, fallback: Instant = Instant.now()): Outcome<List<Quote>> {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull()
            ?: return Outcome.Failure(AppError.DataUnavailable(null, "json: invalid body"))
        val records = collect(root, SEARCH_DEPTH)
        if (records.isEmpty()) return Outcome.Failure(AppError.DataUnavailable(null, "json: no record array"))
        val wanted = expected.map { it.canonical }.toSet()
        val quotes = records.mapNotNull { record -> toQuote(record, wanted, fallback) }
        if (quotes.isEmpty()) return Outcome.Failure(AppError.DataUnavailable(null, "json: no parsable quote"))
        return Outcome.Success(quotes)
    }

    private data class Record(val key: String?, val value: JsonObject)

    private fun collect(node: JsonElement, depth: Int): List<Record> = when (node) {
        is JsonArray -> node.mapNotNull { it as? JsonObject }.map { Record(null, it) }
        is JsonObject -> keyedRecords(node) ?: if (depth <= 0) {
            emptyList()
        } else {
            node.values.firstNotNullOfOrNull { child ->
                collect(child, depth - 1).takeIf { it.isNotEmpty() }
            } ?: emptyList()
        }
        else -> emptyList()
    }

    /** 形如 `{"600519.SH":{"price":...}}` 的映射表。 */
    private fun keyedRecords(node: JsonObject): List<Record>? {
        if (node.isEmpty()) return null
        val entries = node.entries
        if (!entries.all { it.value is JsonObject && CODE_LIKE.matches(it.key) }) return null
        return entries.map { Record(it.key, it.value as JsonObject) }
    }

    private fun toQuote(record: Record, wanted: Set<String>, fallback: Instant): Quote? {
        val rawCode = textOf(record.value, CODE_KEYS) ?: record.key ?: return null
        val ref = codeOf(rawCode) ?: return null
        if (ref.canonical !in wanted) return null
        val last = doubleOf(record.value, PRICE_KEYS) ?: return null
        val prev = doubleOf(record.value, PREV_KEYS) ?: 0.0
        if (last <= 0.0 && prev <= 0.0) return null
        return Quote(
            code = ref.canonical,
            last = last,
            open = doubleOf(record.value, OPEN_KEYS) ?: 0.0,
            high = doubleOf(record.value, HIGH_KEYS) ?: 0.0,
            low = doubleOf(record.value, LOW_KEYS) ?: 0.0,
            prevClose = prev,
            volume = doubleOf(record.value, VOLUME_KEYS)?.toLong() ?: 0L,
            turnover = doubleOf(record.value, TURNOVER_KEYS) ?: 0.0,
            timestamp = timeOf(record.value) ?: fallback,
        )
    }

    /** 兼容 `SH600519`、`sh600519`、`600519`、`600519.SH`、`1.600519`。 */
    private fun codeOf(raw: String): SymbolRef? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return runCatching { CodeCodec.parse(text) }.getOrNull()
            ?: runCatching { CodeCodec.parsePlatform(text) }.getOrNull()
            ?: text.takeIf { it.length == CODE_LENGTH && it.all(Char::isDigit) }?.let { CodeCodec.canonicalOf(it) }
                ?.let { runCatching { CodeCodec.parse(it) }.getOrNull() }
    }

    private fun textOf(obj: JsonObject, keys: List<String>): String? {
        val hit = valueOf(obj, keys) as? JsonPrimitive ?: return null
        val text = hit.content.trim()
        return text.takeIf { it.isNotEmpty() && it != "-" }
    }

    private fun doubleOf(obj: JsonObject, keys: List<String>): Double? =
        textOf(obj, keys)?.toDoubleOrNull()

    private fun timeOf(obj: JsonObject): Instant? {
        val primitive = valueOf(obj, TIME_KEYS) as? JsonPrimitive ?: return null
        val number = primitive.longOrNull ?: return null
        return if (number > EPOCH_MILLIS_FLOOR) Instant.ofEpochMilli(number) else Instant.ofEpochSecond(number)
    }

    private fun valueOf(obj: JsonObject, keys: List<String>): JsonElement? {
        val lower = obj.keys.associateBy { it.lowercase() }
        keys.forEach { key -> lower[key]?.let { return obj[it] } }
        return null
    }

    /** 毫秒与秒的分界：2000 年以后的时间戳都大于 1e11（秒级要到 5138 年）。 */
    private const val EPOCH_MILLIS_FLOOR = 100_000_000_000L
}
