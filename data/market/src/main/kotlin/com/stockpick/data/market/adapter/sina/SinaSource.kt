package com.stockpick.data.market.adapter.sina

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
 * 新浪财经：`https://hq.sinajs.cn/list=sh600519`。
 * 必须带 `Referer`，否则返回 403；报文小，作备选源。
 */
class SinaSource(
    private val transport: QuoteTransport,
    private val now: () -> Instant = Instant::now,
) : MarketDataSource {
    override val descriptor = SourceDescriptor(
        id = ID,
        displayName = "新浪财经",
        capabilities = setOf(Capability.SNAPSHOT, Capability.BATCH, Capability.DEPTH),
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
        val url = BASE_URL + refs.joinToString(",") { CodeCodec.toSina(it) }
        return when (val result = transport.get(url, HEADERS)) {
            is Outcome.Failure -> result
            is Outcome.Success -> SinaParser.parse(result.data.body, refs, now())
        }
    }

    companion object {
        const val ID = "sina"
        private const val BASE_URL = "https://hq.sinajs.cn/list="
        private const val MAX_CODES = 50
        private const val EXPECTED_LATENCY_MS = 150
        private const val QUOTA_PER_MINUTE = 60
        private const val PRIOR_SCORE = 60.0
        private val HEADERS = mapOf(
            "Referer" to "https://finance.sina.com.cn",
            "User-Agent" to "Mozilla/5.0 (StockPick)",
        )
    }
}

/**
 * 新浪报文解析：`var hq_str_sh600519="贵州茅台,1431.0,1429.0,...";`
 * 字段按逗号分隔，价格/量/额均为原始单位（股、元），无需换算。
 */
object SinaParser {
    private const val IDX_NAME = 0
    private const val IDX_OPEN = 1
    private const val IDX_PREV_CLOSE = 2
    private const val IDX_LAST = 3
    private const val IDX_HIGH = 4
    private const val IDX_LOW = 5
    private const val IDX_VOLUME = 8
    private const val IDX_TURNOVER = 9
    private const val IDX_DATE = 30
    private const val IDX_TIME = 31
    private const val MIN_FIELDS = 32
    private const val ASIA_SHANGHAI = "Asia/Shanghai"

    private val ENTRY = Regex("var hq_str_([a-z]{2}\\d{6})=\"([^\"]*)\"")
    private val DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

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
            return Outcome.Failure(AppError.DataUnavailable(null, "sina: no parsable quote"))
        }
        return Outcome.Success(quotes)
    }

    @Suppress("LongMethod")
    private fun parseOne(ref: SymbolRef, payload: String, fallback: Instant): Quote? {
        val fields = payload.split(',')
        if (fields.size < MIN_FIELDS) return null
        if (fields[IDX_NAME].isBlank()) return null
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
            volume = fields[IDX_VOLUME].toLongOrNull() ?: 0L,
            turnover = fields[IDX_TURNOVER].toDoubleOrNull() ?: 0.0,
            timestamp = parseTime(fields[IDX_DATE], fields[IDX_TIME], fallback),
        )
    }

    private fun parseTime(date: String, time: String, fallback: Instant): Instant {
        if (date.isBlank() || time.isBlank()) return fallback
        return runCatching {
            LocalDateTime.parse("$date $time", DATE_TIME).atZone(ZoneId.of(ASIA_SHANGHAI)).toInstant()
        }.getOrDefault(fallback)
    }
}

