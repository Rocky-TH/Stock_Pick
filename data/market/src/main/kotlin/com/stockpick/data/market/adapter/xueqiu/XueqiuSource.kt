package com.stockpick.data.market.adapter.xueqiu

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.data.market.codec.SymbolRef
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.QuoteTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * 雪球：`https://stock.xueqiu.com/v5/stock/realtime/quotec.json?symbol=SH600519,SZ000001`。
 *
 * 与其余三家不同，雪球必须带登录态 Cookie（`xq_a_token` 等），否则 400/401。
 * 因此：
 * - `isReady=false` 时路由器直接把它剔除，不参与打分（避免把"没配置"误记成"平台故障"）
 * - 凭证从外部注入（`cookieProvider`），不在仓库里存任何 token
 */
class XueqiuSource(
    private val transport: QuoteTransport,
    private val cookieProvider: () -> String?,
) : MarketDataSource {
    override val descriptor = SourceDescriptor(
        id = ID,
        displayName = "雪球",
        capabilities = setOf(Capability.SNAPSHOT, Capability.BATCH),
        maxPerRequest = MAX_CODES,
        expectedLatencyMs = EXPECTED_LATENCY_MS,
        quotaPerMinute = QUOTA_PER_MINUTE,
        requiresAuth = true,
        priorScore = PRIOR_SCORE,
    )

    override val isReady: Boolean get() = cookieProvider()?.isNotBlank() == true

    override suspend fun snapshot(codes: List<String>): Outcome<List<Quote>> {
        val cookie = cookieProvider()?.trim().orEmpty()
        if (cookie.isBlank()) return Outcome.Failure(AppError.Unauthorized)
        val refs = try {
            codes.map(CodeCodec::parse)
        } catch (error: IllegalArgumentException) {
            return Outcome.Failure(AppError.InvalidConfig("codes", error.message.orEmpty()))
        }
        if (refs.isEmpty()) return Outcome.Failure(AppError.InvalidConfig("codes", "empty"))
        if (refs.size > MAX_CODES) {
            return Outcome.Failure(AppError.InvalidConfig("codes", "too many codes: ${refs.size}"))
        }
        val url = BASE_URL + refs.joinToString(",") { CodeCodec.toXueqiu(it) }
        val headers = HEADERS + ("Cookie" to cookie)
        return when (val result = transport.get(url, headers)) {
            is Outcome.Failure -> result
            is Outcome.Success -> XueqiuParser.parse(result.data.body, refs)
        }
    }

    companion object {
        const val ID = "xueqiu"
        private const val BASE_URL = "https://stock.xueqiu.com/v5/stock/realtime/quotec.json?symbol="
        private const val MAX_CODES = 50
        private const val EXPECTED_LATENCY_MS = 400
        private const val QUOTA_PER_MINUTE = 120
        private const val PRIOR_SCORE = 45.0
        private val HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (StockPick)",
            "Accept" to "application/json",
        )
    }
}

/**
 * 雪球报文解析，兼容两种外层结构：
 * - `{"data":[{"symbol":"SH600519","current":1485.75,...}]}`
 * - `{"data":{"items":[{"quote":{...}}]}}`（批量接口）
 *
 * 字段：`current` 最新价、`last_close` 昨收、`open` 今开、`high`/`low`、`volume`、`amount`、`timestamp`（毫秒）。
 */
object XueqiuParser {
    fun parse(
        body: String,
        expected: List<SymbolRef>,
        fallback: java.time.Instant = java.time.Instant.now(),
    ): Outcome<List<Quote>> {
        val elements = runCatching { extract(Json.parseToJsonElement(body)) }.getOrNull()
        if (elements.isNullOrEmpty()) {
            return Outcome.Failure(AppError.DataUnavailable(null, "xueqiu: no data node"))
        }
        val codes = expected.map { it.canonical }.toSet()
        val quotes = elements.mapNotNull { node ->
            val obj = node.jsonObject
            val symbol = obj["symbol"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val ref = runCatching { CodeCodec.parsePlatform(symbol) }.getOrNull() ?: return@mapNotNull null
            if (ref.canonical !in codes) return@mapNotNull null
            toQuote(ref, obj, fallback)
        }
        if (quotes.isEmpty()) {
            return Outcome.Failure(AppError.DataUnavailable(null, "xueqiu: no parsable quote"))
        }
        return Outcome.Success(quotes)
    }

    private fun extract(root: kotlinx.serialization.json.JsonElement): List<kotlinx.serialization.json.JsonElement> {
        val data = root.jsonObject["data"] ?: return emptyList()
        return when (data) {
            is JsonArray -> data.toList()
            is JsonObject -> data["items"]?.let { items ->
                (items as? JsonArray)?.mapNotNull { item ->
                    item.jsonObject["quote"] ?: item
                }
            } ?: emptyList()
            else -> emptyList()
        }
    }

    private fun toQuote(ref: SymbolRef, obj: JsonObject, fallback: java.time.Instant): Quote? {
        val last = obj.doubleOrNull("current") ?: return null
        val prevClose = obj.doubleOrNull("last_close") ?: 0.0
        if (last <= 0.0 && prevClose <= 0.0) return null
        val timestampMs = obj["timestamp"]?.jsonPrimitive?.longOrNull
            ?: obj["time"]?.jsonPrimitive?.longOrNull
            ?: 0L
        return Quote(
            code = ref.canonical,
            last = last,
            open = obj.doubleOrNull("open") ?: 0.0,
            high = obj.doubleOrNull("high") ?: 0.0,
            low = obj.doubleOrNull("low") ?: 0.0,
            prevClose = prevClose,
            volume = obj.doubleOrNull("volume")?.toLong() ?: 0L,
            turnover = obj.doubleOrNull("amount") ?: 0.0,
            timestamp = if (timestampMs > 0) java.time.Instant.ofEpochMilli(timestampMs) else fallback,
        )
    }

    private fun JsonObject.doubleOrNull(key: String): Double? =
        this[key]?.jsonPrimitive?.content?.let { text ->
            text.takeIf { it != "-" && it.isNotBlank() }?.toDoubleOrNull()
        }
}

