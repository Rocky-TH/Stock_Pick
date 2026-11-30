package com.stockpick.data.market.kline

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.spi.KlineSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * 腾讯历史日线：`web.ifzq.gtimg.cn/appstock/app/fqkline/get`。
 *
 * 报文 `data.{code}.qfqday[]` 每行 `日期,开,收,高,低,量`；
 * 与东财相比少成交额、多一个 `qt` 节点（可取股票名称）。
 * 选它作首选是因为腾讯行情通道在主网络下已验证可达。
 */
class TencentKlineSource(private val transport: QuoteTransport) : KlineSource {
    override suspend fun daily(code: String, limit: Int, refresh: Boolean): Outcome<KlineSeries> {
        val ref = runCatching { CodeCodec.parse(code) }.getOrElse {
            return Outcome.Failure(AppError.InvalidConfig("code", "非法代码：$code"))
        }
        val symbol = CodeCodec.toTencent(ref)
        var lastError: AppError? = null
        for (host in HOSTS) {
            val url = "$host?param=$symbol,day,,,$limit,qfq"
            when (val response = transport.get(url, HEADERS)) {
                is Outcome.Success -> {
                    val series = KlineParser.parse(code, response.data.body) { body -> parseTencent(body, symbol) }
                    if (series is Outcome.Success) return series
                    lastError = (series as Outcome.Failure).error
                }
                is Outcome.Failure -> lastError = response.error
            }
        }
        return Outcome.Failure(lastError ?: AppError.DataUnavailable(code, "kline: no host"))
    }

    companion object {
        /**
         * 同一接口的两个域名。实测 `web.ifzq.gtimg.cn` 会被部分网络出口直接回 HTTP 501，
         * 而 `ifzq.gtimg.cn` 正常；反过来也有只通 `web.` 的网络，所以两个都试一遍。
         */
        private val HOSTS = listOf(
            "https://ifzq.gtimg.cn/appstock/app/fqkline/get",
            "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get",
        )
        private val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (StockPick)")

        private const val F_OPEN = 1
        private const val F_CLOSE = 2
        private const val F_HIGH = 3
        private const val F_LOW = 4
        private const val F_VOLUME = 5
        private const val MIN_FIELDS = 6

        /** `qt` 数组第 2 项是名称。 */
        private const val NAME_INDEX = 1

        /** 腾讯列序：日期、开、收、高、低、量（无成交额，用成交量占位）。 */
        internal val COLUMNS = KlineColumns(
            minFields = MIN_FIELDS,
            open = F_OPEN,
            close = F_CLOSE,
            high = F_HIGH,
            low = F_LOW,
            volume = F_VOLUME,
            amount = F_VOLUME,
        )

        internal fun parseTencent(body: String, symbol: String): ParsedKlines? {
            return runCatching {
                val data = Json.parseToJsonElement(body).jsonObject["data"] as? JsonObject
                    ?: return@runCatching null
                val node = data[symbol] as? JsonObject ?: return@runCatching null
                val dayArray = node["qfqday"]?.jsonArray ?: node["day"]?.jsonArray ?: return@runCatching null
                val rows = dayArray.map { element ->
                    element.jsonArray.mapNotNull { (it as? JsonPrimitive)?.content }.joinToString(",")
                }
                val name = (node["qt"]?.jsonObject?.get(symbol)?.jsonArray?.getOrNull(NAME_INDEX) as? JsonPrimitive)
                    ?.content
                ParsedKlines(name, rows) { line -> parseRow(line, COLUMNS) }
            }.getOrNull()
        }
    }
}

/** 缓存 + 双源降级：首选腾讯，失败自动换东财；两边都失败才读旧缓存。 */
class CachingKlineSource(
    private val primary: KlineSource,
    private val fallback: KlineSource,
    private val cache: KlineCache,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = TTL_MS,
) : KlineSource {
    override suspend fun daily(code: String, limit: Int, refresh: Boolean): Outcome<KlineSeries> {
        if (!refresh) cache.load(code, clock(), ttlMs)?.let { return Outcome.Success(it) }
        val primaryResult = runCatching { primary.daily(code, limit, refresh) }.getOrNull()
        if (primaryResult is Outcome.Success) {
            cache.save(primaryResult.data, clock())
            return primaryResult
        }
        val fallbackResult = runCatching { fallback.daily(code, limit, refresh) }.getOrNull()
        if (fallbackResult is Outcome.Success) {
            cache.save(fallbackResult.data, clock())
            return fallbackResult
        }
        cache.loadAny(code)?.let { return Outcome.Success(it) }
        return primaryResult ?: fallbackResult
            ?: Outcome.Failure(AppError.DataUnavailable(code, "kline: all sources failed"))
    }

    override suspend fun flush() = cache.flush()

    companion object {
        const val CACHE_FILE = "kline.json"
        const val TTL_MS = 6 * 60 * 60 * 1000L
    }
}
