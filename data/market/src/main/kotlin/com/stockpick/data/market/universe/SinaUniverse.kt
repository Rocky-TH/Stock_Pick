package com.stockpick.data.market.universe

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 全市场清单的备选来源：东财 `clist` 断流时由新浪行情中心顶上。 */
interface UniverseFetcher {
    suspend fun fetch(scope: UniverseScope): Outcome<List<UniverseEntry>>
}

/**
 * 新浪行情中心的全 A 清单：`Market_Center.getHQNodeData`，每页固定 100 条。
 *
 * 与东财 `clist` 互为备份（2026-12 实测东财该接口会直接断流，新浪仍可用）；
 * 返回的 `symbol` 形如 `sh600519` / `sz000001` / `bj920000`，北交所按全 A 口径剔除。
 */
class SinaUniverse(private val transport: QuoteTransport) : UniverseFetcher {

    override suspend fun fetch(scope: UniverseScope): Outcome<List<UniverseEntry>> {
        val collected = LinkedHashMap<String, UniverseEntry>()
        for (page in 1..MAX_PAGES) {
            val entries = when (val result = transport.get(buildUrl(page), HEADERS)) {
                is Outcome.Failure -> return result
                is Outcome.Success -> SinaUniverseParser.parse(result.data.body)
                    ?: return Outcome.Failure(AppError.DataUnavailable(null, "sina universe: bad page $page"))
            }
            if (entries.isEmpty()) break
            entries.filter { scope.accepts(it.symbol) }.forEach { collected.putIfAbsent(it.symbol, it) }
            if (entries.size < PAGE_SIZE) break
        }
        if (collected.isEmpty()) {
            return Outcome.Failure(AppError.DataUnavailable(null, "sina universe: empty list"))
        }
        return Outcome.Success(collected.values.toList())
    }

    private fun buildUrl(page: Int): String =
        "$ENDPOINT/$PATH?page=$page&num=$PAGE_SIZE&sort=symbol&asc=1&node=$NODE&symbol=&_s_r_a=page"

    private companion object {
        const val ENDPOINT = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php"
        const val PATH = "Market_Center.getHQNodeData"
        const val NODE = "hs_a"
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 120
        val HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (StockPick)",
            "Referer" to "https://finance.sina.com.cn/",
        )

        /** 深市按 `.SZ` 过滤；全 A 已由解析器剔除北交所。 */
        fun UniverseScope.accepts(symbol: String): Boolean = when (this) {
            UniverseScope.ALL_A -> true
            UniverseScope.SZSE -> symbol.endsWith(".SZ")
        }
    }
}

/** 新浪清单报文解析：数组里每条含 `symbol`（sh600519）、`code`、`name`。 */object SinaUniverseParser {
    fun parse(body: String): List<UniverseEntry>? {
        val array = runCatching { Json.parseToJsonElement(body) as? JsonArray }.getOrNull() ?: return null
        return array.mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val name = (obj["name"] as? JsonPrimitive)?.content.orEmpty()
            val symbol = normalize((obj["symbol"] as? JsonPrimitive)?.content.orEmpty()) ?: return@mapNotNull null
            UniverseEntry(symbol, name)
        }
    }

    /** `sh600519` → `600519.SH`；北交所（`bj…`）返回 null，与全 A 口径保持一致。 */
    private fun normalize(raw: String): String? {
        if (raw.length != PREFIXED_LENGTH) return null
        val code = raw.substring(PREFIX_LENGTH)
        if (!code.all(Char::isDigit)) return null
        return when (raw.take(PREFIX_LENGTH).lowercase()) {
            "sh" -> "$code.SH"
            "sz" -> "$code.SZ"
            else -> null
        }
    }

    private const val PREFIX_LENGTH = 2
    private const val PREFIXED_LENGTH = 8
    private val Json = Json { ignoreUnknownKeys = true }
}
