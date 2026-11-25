package com.stockpick.data.market.adapter.eastmoney

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.QuoteTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Instant

/**
 * 东方财富：`https://push2.eastmoney.com/api/qt/ulist.np/get`。
 * 字段最全（含秒级时间戳），JSON 报文略大，作次选源。
 *
 * `fltt=2` 让价格以浮点返回，避免各标的精度换算差异。
 */
class EastmoneySource(
    private val transport: QuoteTransport,
    private val now: () -> Instant = Instant::now,
) : MarketDataSource {
    override val descriptor = SourceDescriptor(
        id = ID,
        displayName = "东方财富",
        capabilities = setOf(Capability.SNAPSHOT, Capability.BATCH),
        maxPerRequest = MAX_CODES,
        expectedLatencyMs = EXPECTED_LATENCY_MS,
        quotaPerMinute = QUOTA_PER_MINUTE,
        priorScore = PRIOR_SCORE,
    )

    override suspend fun snapshot(codes: List<String>): Outcome<List<Quote>> {
        val refs = try {
            codes.map(CodeCodec::parse)
        } catch (error: IllegalArgumentException) {
            return Outcome.Failure(AppError.InvalidConfig("codes", error.message.orEmpty()))
        }
        if (refs.isEmpty()) return Outcome.Failure(AppError.InvalidConfig("codes", "empty"))
        val url = BASE_URL + refs.joinToString(",") { CodeCodec.toEastmoney(it) }
        return when (val result = transport.get(url)) {
            is Outcome.Failure -> result
            is Outcome.Success -> EastmoneyParser.parse(result.data.body, now())
        }
    }

    companion object {
        const val ID = "eastmoney"
        private const val MAX_CODES = 100
        private const val EXPECTED_LATENCY_MS = 400
        private const val QUOTA_PER_MINUTE = 60
        private const val PRIOR_SCORE = 55.0
        private const val FIELDS = "f2,f3,f5,f6,f12,f13,f14,f15,f16,f17,f18,f124"
        private const val BASE_URL =
            "https://push2.eastmoney.com/api/qt/ulist.np/get?fltt=2&invt=2&fields=$FIELDS&secids="
    }
}

/** 东方财富 JSON 解析：`"-"` 表示停牌/无数据，统一按缺失处理。 */
object EastmoneyParser {
    private const val HAND_TO_SHARES = 100L
    private const val KEY_DATA = "data"
    private const val KEY_DIFF = "diff"

    fun parse(body: String, fallback: Instant): Outcome<List<Quote>> {
        val diff = extractDiff(body)
            ?: return Outcome.Failure(AppError.DataUnavailable(null, "eastmoney: no data node"))
        val quotes = diff.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            parseOne(item, fallback)
        }
        if (quotes.isEmpty()) {
            return Outcome.Failure(AppError.DataUnavailable(null, "eastmoney: no parsable quote"))
        }
        return Outcome.Success(quotes)
    }

    private fun extractDiff(body: String): JsonArray? = runCatching {
        val root = Json.parseToJsonElement(body).jsonObject
        root[KEY_DATA]?.jsonObject?.get(KEY_DIFF) as? JsonArray
    }.getOrNull()

    private fun parseOne(item: JsonObject, fallback: Instant): Quote? {
        val code = item.string("f12") ?: return null
        val last = item.double("f2") ?: return null
        val prevClose = item.double("f18") ?: return null
        if (last <= 0.0 && prevClose <= 0.0) return null
        return Quote(
            code = CodeCodec.canonicalOf(code),
            last = last,
            open = item.double("f17") ?: 0.0,
            high = item.double("f15") ?: 0.0,
            low = item.double("f16") ?: 0.0,
            prevClose = prevClose,
            volume = (item.double("f5")?.toLong() ?: 0L) * HAND_TO_SHARES,
            turnover = item.double("f6") ?: 0.0,
            timestamp = item.long("f124")?.let { Instant.ofEpochSecond(it) } ?: fallback,
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "-" }

    private fun JsonObject.double(key: String): Double? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.content.toDoubleOrNull()
    }

    private fun JsonObject.long(key: String): Long? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.content.toLongOrNull()
    }
}

