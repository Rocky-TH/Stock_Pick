package com.stockpick.data.market.adapter.tencent

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.data.market.codec.SymbolRef
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.SourceDescriptor
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.QuoteTransport
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 腾讯行情：`https://qt.gtimg.cn/q=sh600519,sz000001`。
 * 一次可带多码，报文小，是默认首选源。
 */
class TencentSource(
    private val transport: QuoteTransport,
    private val now: () -> Instant = Instant::now,
) : MarketDataSource {
    override val descriptor = SourceDescriptor(
        id = ID,
        displayName = "腾讯行情",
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
        val url = BASE_URL + refs.joinToString(",") { CodeCodec.toTencent(it) }
        return when (val result = transport.get(url)) {
            is Outcome.Failure -> result
            is Outcome.Success -> TencentParser.parse(result.data.body, refs, now())
        }
    }

    companion object {
        const val ID = "tencent"
        private const val BASE_URL = "https://qt.gtimg.cn/q="
        private const val MAX_CODES = 50
        private const val EXPECTED_LATENCY_MS = 150
        private const val QUOTA_PER_MINUTE = 120
        private const val PRIOR_SCORE = 70.0
    }
}

/**
 * 腾讯报文解析：纯函数。
 * 报文形如 `v_sh600519="1~贵州茅台~600519~1435.00~...";`，字段用 `~` 分隔。
 */
object TencentParser {
    private const val IDX_LAST = 3
    private const val IDX_PREV_CLOSE = 4
    private const val IDX_OPEN = 5
    private const val IDX_VOLUME_HAND = 6
    private const val IDX_TIME = 30
    private const val IDX_HIGH = 33
    private const val IDX_LOW = 34
    private const val IDX_TURNOVER_WAN = 37
    private const val MIN_FIELDS = 35
    private const val SHARES_PER_HAND = 100L
    private const val YUAN_PER_WAN = 10_000.0
    private const val TIME_LENGTH = 14
    private const val ASIA_SHANGHAI = "Asia/Shanghai"

    private val ENTRY = Regex("v_([a-z]{2}\\d{6})=\"([^\"]*)\"")
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    fun parse(body: String, expected: List<SymbolRef>, fallback: Instant): Outcome<List<Quote>> {
        val codes = expected.map { it.canonical }.toSet()
        val quotes = ENTRY.findAll(body).mapNotNull { match ->
            val ref = runCatching { CodeCodec.parsePlatform(match.groupValues[1]) }.getOrNull()
            if (ref == null || ref.canonical !in codes) {
                null
            } else {
                parseOne(ref, match.groupValues[2], fallback)
            }
        }.toList()
        if (quotes.isEmpty()) {
            return Outcome.Failure(AppError.DataUnavailable(null, "tencent: no parsable quote"))
        }
        return Outcome.Success(quotes)
    }

    private fun parseOne(ref: SymbolRef, payload: String, fallback: Instant): Quote? {
        val fields = payload.split('~')
        if (fields.size < MIN_FIELDS) return null
        val last = fields[IDX_LAST].toDoubleOrNull() ?: return null
        val prevClose = fields[IDX_PREV_CLOSE].toDoubleOrNull() ?: return null
        if (last <= 0.0 && prevClose <= 0.0) return null
        return Quote(
            code = ref.canonical,
            last = last,
            open = fields[IDX_OPEN].toDoubleOrNull() ?: 0.0,
            high = fields[IDX_HIGH].toDoubleOrNull() ?: 0.0,
            low = fields[IDX_LOW].toDoubleOrNull() ?: 0.0,
            prevClose = prevClose,
            volume = (fields[IDX_VOLUME_HAND].toLongOrNull() ?: 0L) * SHARES_PER_HAND,
            turnover = (fields.getOrNull(IDX_TURNOVER_WAN)?.toDoubleOrNull() ?: 0.0) * YUAN_PER_WAN,
            timestamp = parseTime(fields[IDX_TIME], fallback),
        )
    }

    private fun parseTime(raw: String, fallback: Instant): Instant {
        if (raw.length != TIME_LENGTH) return fallback
        return runCatching {
            LocalDateTime.parse(raw, TIME_FORMAT).atZone(ZoneId.of(ASIA_SHANGHAI)).toInstant()
        }.getOrDefault(fallback)
    }
}
