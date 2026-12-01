package com.stockpick.data.market.universe

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 内置股票池的真实成分来源：东方财富全市场清单（`push2/clist/get`）。
 *
 * 实测约束：该接口单页最多返回 100 条，全 A 股 5565 只得翻 56 页，所以必须缓存。
 * 缓存策略：`universe.json` 记每个口径的抓取时间，默认 12 小时内直接读缓存；
 * 抓取失败时回退到旧缓存（宁可用昨天的清单，也不让池子空着）。
 */
class EastmoneyUniverse(
    private val transport: QuoteTransport,
    private val cache: UniverseCache,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = TTL_MS,
    private val seed: List<UniverseEntry> = emptyList(),
) : StockUniverse {

    override suspend fun list(scope: UniverseScope, force: Boolean): Outcome<List<UniverseEntry>> {
        val cached = withContext(Dispatchers.IO) { cache.load(scope) }
        val fresh = cached != null && clock() - cached.fetchedAt in 0..ttlMs
        if (!force && fresh) return Outcome.Success(cached.entries)
        return when (val fetched = fetch(scope)) {
            is Outcome.Success -> {
                withContext(Dispatchers.IO) { cache.save(scope, clock(), fetched.data) }
                fetched
            }
            is Outcome.Failure -> fallback(scope, fetched, cached)
        }
    }

    /** 兜底顺序：新浪清单 → 出厂种子（落盘后下次直接命中缓存）→ 旧缓存 → 报错。 */
    private suspend fun fallback(
        scope: UniverseScope,
        eastmoneyError: Outcome.Failure,
        cached: UniverseCache.Cached?,
    ): Outcome<List<UniverseEntry>> {
        val fromSina = SinaUniverse(transport).fetch(scope)
        if (fromSina is Outcome.Success) return persist(scope, fromSina.data)
        val fromSeed = SeedUniverse.scopeOf(seed, scope)
        if (fromSeed.isNotEmpty()) return persist(scope, fromSeed)
        return cached?.let { Outcome.Success(it.entries) } ?: eastmoneyError
    }

    private suspend fun persist(scope: UniverseScope, entries: List<UniverseEntry>): Outcome<List<UniverseEntry>> {
        withContext(Dispatchers.IO) { cache.save(scope, clock(), entries) }
        return Outcome.Success(entries)
    }

    private suspend fun fetch(scope: UniverseScope): Outcome<List<UniverseEntry>> {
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

    companion object {
        const val CACHE_FILE = "universe.json"
        const val TTL_MS = 12L * 60 * 60 * 1000

        fun create(transport: QuoteTransport, file: File, seed: List<UniverseEntry> = emptyList()): EastmoneyUniverse =
            EastmoneyUniverse(transport, UniverseCache(file), seed = seed)

        /** 沪市主板 + 科创板 + 深市主板 + 创业板；不含北交所。 */
        private const val BOARDS_ALL_A = "m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23"
        private const val BOARDS_SZSE = "m:0+t:6,m:0+t:80"
        private const val ENDPOINT = "https://push2.eastmoney.com/api/qt/clist/get"
        private const val FIELDS = "f12,f13,f14"
        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 100

        /** 每页最多试 3 次，间隔 0.4s：顺序翻 56 页时偶发断流，重试即可恢复。 */
        private const val ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 400L
        private val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (StockPick)")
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

/** `universe.json` 存档：版本 + 每个口径一份带时间戳的清单。 */
class UniverseCache(private val file: File, private val json: Json = Json { ignoreUnknownKeys = true }) {
    data class Cached(val fetchedAt: Long, val entries: List<UniverseEntry>)

    fun load(scope: UniverseScope): Cached? {
        if (!file.isFile) return null
        val dto = runCatching { json.decodeFromString<CacheDto>(file.readText()) }.getOrNull() ?: return null
        if (dto.version != VERSION) return null
        val scopeDto = dto.scopes[scope.name] ?: return null
        return Cached(scopeDto.fetchedAt, scopeDto.entries.map { UniverseEntry(it.s, it.n) })
    }

    fun save(scope: UniverseScope, fetchedAt: Long, entries: List<UniverseEntry>) {
        runCatching {
            val parent = file.parentFile ?: return@runCatching
            val current = runCatching { json.decodeFromString<CacheDto>(file.readText()) }.getOrNull() ?: CacheDto()
            val next = current.copy(
                scopes = current.scopes + (
                    scope.name to ScopeDto(fetchedAt, entries.map { EntryDto(it.symbol, it.name) })
                    ),
            )
            parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(next))
            moveAtomically(tmp, file)
        }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        const val VERSION = 1
    }
}

@Serializable
private data class CacheDto(val version: Int = 1, val scopes: Map<String, ScopeDto> = emptyMap())

@Serializable
private data class ScopeDto(val fetchedAt: Long = 0L, val entries: List<EntryDto> = emptyList())

@Serializable
private data class EntryDto(val s: String, val n: String = "")
