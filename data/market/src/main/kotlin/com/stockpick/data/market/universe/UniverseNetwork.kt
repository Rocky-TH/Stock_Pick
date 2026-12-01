package com.stockpick.data.market.universe

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 清单的联网来源：抽成接口，便于单测用「数调用次数」的假实现。 */
interface UniverseSource {
    suspend fun fetch(scope: UniverseScope): Outcome<List<UniverseEntry>>
}

/**
 * 全 A 清单的联网获取：东财 `clist` → 新浪行情中心 → 出厂种子。
 *
 * 只负责「怎么拿到一份清单」，不做任何落盘；落库由 [PersistentUniverse] 负责，
 * 保证「先查库、库空才联网」这条规则只有一处实现。
 */
class UniverseNetwork(
    private val transport: QuoteTransport,
    private val seed: List<UniverseEntry> = emptyList(),
) : UniverseSource {
    override suspend fun fetch(scope: UniverseScope): Outcome<List<UniverseEntry>> {
        val fromEastmoney = fetchEastmoney(scope)
        if (fromEastmoney is Outcome.Success) return fromEastmoney
        val fromSina = SinaUniverse(transport).fetch(scope)
        if (fromSina is Outcome.Success) return fromSina
        val fromSeed = SeedUniverse.scopeOf(seed, scope)
        if (fromSeed.isNotEmpty()) return Outcome.Success(fromSeed)
        return fromSina
    }

    private suspend fun fetchEastmoney(scope: UniverseScope): Outcome<List<UniverseEntry>> {
        val collected = LinkedHashMap<String, UniverseEntry>()
        var total = 0
        for (page in 1..MAX_PAGES) {
            val parsed = when (val result = fetchPage(scope, page)) {
                is Outcome.Failure -> return result
                is Outcome.Success -> result.data
            }
            total = parsed.total
            if (parsed.entries.isEmpty()) break
            parsed.entries.forEach { collected.putIfAbsent(it.symbol, it) }
            if (collected.size >= total) break
        }
        if (collected.isEmpty()) {
            return Outcome.Failure(AppError.DataUnavailable(null, "universe: empty list"))
        }
        return Outcome.Success(collected.values.toList())
    }

    /**
     * 单页抓取：56 页顺序请求时偶发服务端提前断流，重试两次再判失败，
     * 避免一页抖动让整个「搜索添加」不可用。
     */
    private suspend fun fetchPage(scope: UniverseScope, page: Int): Outcome<UniverseParser.Page> {
        var last: Outcome<UniverseParser.Page> =
            Outcome.Failure(AppError.DataUnavailable(null, "universe: page $page"))
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_DELAY_MS)
            last = when (val response = transport.get(buildUrl(scope, page), HEADERS)) {
                is Outcome.Failure -> response
                is Outcome.Success -> UniverseParser.parse(response.data.body)
                    ?.let { Outcome.Success(it) }
                    ?: Outcome.Failure(AppError.DataUnavailable(null, "universe: bad page $page"))
            }
            if (last is Outcome.Success) return last
        }
        return last
    }

    private fun buildUrl(scope: UniverseScope, page: Int): String {
        val boards = when (scope) {
            UniverseScope.ALL_A -> BOARDS_ALL_A
            UniverseScope.SZSE -> BOARDS_SZSE
        }
        return "$ENDPOINT?pn=$page&pz=$PAGE_SIZE&po=1&np=1&fltt=2&invt=2&fid=f12&fs=$boards&fields=$FIELDS"
    }

    private companion object {
        /** 沪市主板 + 科创板 + 深市主板 + 创业板；不含北交所。 */
        const val BOARDS_ALL_A = "m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23"
        const val BOARDS_SZSE = "m:0+t:6,m:0+t:80"
        const val ENDPOINT = "https://push2.eastmoney.com/api/qt/clist/get"
        const val FIELDS = "f12,f13,f14"
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 100

        /** 每页最多试 3 次，间隔 0.4s：顺序翻 56 页时偶发断流，重试即可恢复。 */
        const val ATTEMPTS = 3
        const val RETRY_DELAY_MS = 400L
        val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (StockPick)")
    }
}

/** 单页解析：`data.total` 总数 + `data.diff[]` 明细。 */
object UniverseParser {
    data class Page(val total: Int, val entries: List<UniverseEntry>)

    fun parse(body: String): Page? {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val data = root["data"] as? JsonObject ?: return null
        val total = data["total"]?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() } ?: 0
        val list = data["diff"] as? JsonArray ?: return Page(total, emptyList())
        val entries = list.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val code = textOf(obj, "f12") ?: return@mapNotNull null
            val name = textOf(obj, "f14").orEmpty()
            if (code.length != CODE_LENGTH || !code.all(Char::isDigit)) return@mapNotNull null
            val market = textOf(obj, "f13")
            val symbol = if (market == EASTMONEY_SH) "$code.SH" else CodeCodec.canonicalOf(code)
            UniverseEntry(symbol, name)
        }
        return Page(total, entries)
    }

    private fun textOf(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && it != "-" }

    private const val CODE_LENGTH = 6
    private const val EASTMONEY_SH = "1"
    private val Json = Json { ignoreUnknownKeys = true }
}
