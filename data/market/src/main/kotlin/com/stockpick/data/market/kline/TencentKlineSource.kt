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

        /** 科创板 688/689 与北交所 43x/83x/87x 的成交量按「股」报，主板与创业板按「手」报。 */
        internal fun columnsFor(symbol: String): KlineColumns {
            val digits = symbol.filter(Char::isDigit)
            val inShares = digits.startsWith(STAR_PREFIX) || digits.startsWith(BJ_43) ||
                digits.startsWith(BJ_83) || digits.startsWith(BJ_87)
            return COLUMNS.copy(volumeInShares = inShares)
        }

        private const val STAR_PREFIX = "68"
        private const val BJ_43 = "43"
        private const val BJ_83 = "83"
        private const val BJ_87 = "87"

        internal fun parseTencent(body: String, symbol: String): ParsedKlines? {
            val columns = columnsFor(symbol)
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
                ParsedKlines(name, rows) { line -> parseRow(line, columns) }
            }.getOrNull()
        }
    }
}

/**
 * 缓存 + 多源降级：按 [sources] 顺序逐个尝试（默认腾讯 → 新浪 → 东财），
 * 任何一环成功即落盘；全链都失败才退回盘上旧数据。
 *
 * 东财在部分网络下会被限流/直接断连，腾讯偶发被 WAF 拦，
 * 所以链上多挂一个新浪：只要有一家通就能出数。
 */
class CachingKlineSource(
    private val sources: List<KlineSource>,
    private val cache: KlineCache,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = TTL_MS,
) : KlineSource {
    /** 本次运行各源成功/失败次数，缓存页用来显示「这条链现在通不通」。 */
    private val hits = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val misses = java.util.concurrent.ConcurrentHashMap<String, Int>()

    override suspend fun daily(code: String, limit: Int, refresh: Boolean): Outcome<KlineSeries> {
        if (!refresh) cache.load(code, clock(), ttlMs)?.let { return Outcome.Success(it) }
        var lastResult: Outcome<KlineSeries>? = null
        for (source in sources) {
            val name = source.javaClass.simpleName
            val result = runCatching { source.daily(code, limit, refresh) }.getOrNull()
            if (result is Outcome.Success) {
                hits.merge(name, 1, Int::plus)
                cache.save(result.data, clock())
                return result
            }
            misses.merge(name, 1, Int::plus)
            if (result != null) lastResult = result
        }
        cache.loadAny(code)?.let { return Outcome.Success(it) }
        return lastResult ?: Outcome.Failure(
            AppError.DataUnavailable(code, "kline: all sources failed (${sourceNames()})"),
        )
    }

    /** 当前源链的可读顺序，如「腾讯 → 新浪 → 东财」。 */
    fun sourceNames(): String = sources.joinToString(" → ") { source ->
        SOURCE_LABELS[source.javaClass.simpleName] ?: source.javaClass.simpleName
    }

    /** 某个源最近一次运行的成功/失败次数；没跑过返回 null。 */
    fun sourceHits(name: String): Pair<Int, Int>? {
        val key = SOURCE_LABELS.entries.firstOrNull { it.value == name }?.key ?: name
        val ok = hits[key] ?: misses[key] ?: return null
        return ok to (misses[key] ?: 0)
    }

    override suspend fun flush() = cache.flush()

    override fun stats() = cache.stats()

    override suspend fun clearCache() = cache.clear()

    /** 只读盘：不看 TTL 也不用网络，「仅用缓存」跑整池靠它。 */
    override suspend fun cachedOnly(code: String): KlineSeries? = cache.loadAny(code)

    companion object {
        /** 缓存目录：`files/market/bars/`，一只票一个文件。 */
        const val CACHE_DIR = "bars"
        const val TTL_MS = 6 * 60 * 60 * 1000L

        /** 源类名 → 展示名。 */
        private val SOURCE_LABELS = mapOf(
            "TencentKlineSource" to "腾讯",
            "SinaKlineSource" to "新浪",
            "EastmoneyKlineSource" to "东财",
        )
    }
}
