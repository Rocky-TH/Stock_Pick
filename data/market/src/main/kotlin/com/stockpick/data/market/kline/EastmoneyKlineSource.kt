package com.stockpick.data.market.kline

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.spi.KlineSource
import com.stockpick.domain.market.spi.QuoteTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.Serializable
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * 东财历史日线：`push2his.eastmoney.com/api/qt/stock/kline/get`。
 *
 * - `klt=101` 日线、`fqt=1` 前复权、`lmt` 控制根数；
 * - 报文 `data.klines` 每行 `日期,开,收,高,低,量,额`；
 * - 本类只负责取数与解析，缓存与降级由 [CachingKlineSource] 统一处理。
 */
class EastmoneyKlineSource(private val transport: QuoteTransport) : KlineSource {
    override suspend fun daily(code: String, limit: Int, refresh: Boolean): Outcome<KlineSeries> {
        val ref = runCatching { CodeCodec.parse(code) }.getOrElse {
            return Outcome.Failure(AppError.InvalidConfig("code", "非法代码：$code"))
        }
        val url = "$BASE_URL?secid=${CodeCodec.toEastmoney(ref)}&klt=101&fqt=1&lmt=$limit" +
            "&end=20500101&fields1=f1,f2,f3,f4,f5,f6&fields2=$FIELDS2"
        return when (val response = transport.get(url, HEADERS)) {
            is Outcome.Failure -> response
            is Outcome.Success -> KlineParser.parse(code, response.data.body, ::parseEastmoney)
        }
    }

    companion object {
        private const val BASE_URL = "https://push2his.eastmoney.com/api/qt/stock/kline/get"
        private const val FIELDS2 = "f51,f52,f53,f54,f55,f56,f57"
        private val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (StockPick)")

        /** `data.klines[]`，每行 7 列。 */
        internal fun parseEastmoney(body: String): ParsedKlines? {
            val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val data = root["data"] as? JsonObject ?: return null
            val rows = (data["klines"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content }
                .orEmpty()
            val name = (data["name"] as? JsonPrimitive)?.content
            return ParsedKlines(name, rows) { line -> parseRow(line, COLUMNS) }
        }

        private const val MIN_FIELDS = 7

        /** 东财列序：日期、开、收、高、低、量、额。 */
        internal val COLUMNS = KlineColumns(
            minFields = MIN_FIELDS,
            open = 1,
            close = 2,
            high = 3,
            low = 4,
            volume = 5,
            amount = 6,
        )
    }
}

/** 各源解析出的原始结果：名称 + 逐行转换函数。 */
internal class ParsedKlines(
    val name: String?,
    val rows: List<String>,
    val convert: (String) -> DailyBar?,
)

/** 报文列位：每行多少列、开收高低量额各在第几列。东财与腾讯列序不同，用同一套解析。 */
internal data class KlineColumns(
    val minFields: Int,
    val open: Int,
    val close: Int,
    val high: Int,
    val low: Int,
    val volume: Int,
    val amount: Int,
)

/** 通用 CSV 行解析：按固定列位取价量，坏行返回 null。 */
internal fun parseRow(line: String, columns: KlineColumns): DailyBar? {
    val parts = line.split(',')
    if (parts.size < columns.minFields) return null
    val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return null
    val open = parseDoubleOrNull(parts[columns.open]) ?: return null
    val close = parseDoubleOrNull(parts[columns.close]) ?: return null
    val high = parseDoubleOrNull(parts[columns.high]) ?: return null
    val low = parseDoubleOrNull(parts[columns.low]) ?: return null
    val volume = parseLongOrNull(parts[columns.volume]) ?: 0L
    val amount = parts.getOrNull(columns.amount)?.let(::parseDoubleOrNull) ?: 0.0
    return DailyBar(date, open, high, low, close, volume, amount)
}

/**
 * 手写十进制解析，替掉 `String.toDoubleOrNull`。
 *
 * Kotlin 的 `toDoubleOrNull` 内部是"正则匹配 + 再转数"，每一行日线要跑 5~7 次，
 * 全池 5565 只 × 90 行 ≈ 300 万次 ICU 正则匹配：实机跑到 800 只左右就在
 * `icu::RegexMatcher::MatchChunkAt` 里 sig6（scudo 映射不到内存）崩掉。
 */
internal fun parseDoubleOrNull(raw: String): Double? {
    var i = 0
    var negative = false
    if (raw.startsWith('-')) { negative = true; i = 1 } else if (raw.startsWith('+')) i = 1
    val intStart = i
    var intPart = 0.0
    while (i < raw.length && raw[i].isDigitAscii()) { intPart = intPart * DECIMAL_BASE + (raw[i] - '0'); i++ }
    var frac = 0.0
    var scale = 1.0
    if (i < raw.length && raw[i] == '.') {
        i++
        while (i < raw.length && raw[i].isDigitAscii()) {
            frac = frac * DECIMAL_BASE + (raw[i] - '0')
            scale *= DECIMAL_BASE
            i++
        }
    }
    if (i != raw.length || (i == intStart)) return null
    val value = intPart + frac / scale
    return if (negative) -value else value
}

internal fun parseLongOrNull(raw: String): Long? {
    var i = 0
    var negative = false
    if (raw.startsWith('-')) { negative = true; i = 1 } else if (raw.startsWith('+')) i = 1
    if (i >= raw.length) return null
    var value = 0L
    while (i < raw.length && raw[i].isDigitAscii()) { value = value * DECIMAL_BASE + (raw[i] - '0'); i++ }
    if (i != raw.length) return null
    return if (negative) -value else value
}

/** 十进制基数；单独命名是为了过 detekt 的 MagicNumber。 */
private const val DECIMAL_BASE = 10

private fun Char.isDigitAscii(): Boolean = this in '0'..'9'

/** 把原始行统一转换成 [KlineSeries]，全空判失败。 */
internal fun buildSeries(code: String, parsed: ParsedKlines): Outcome<KlineSeries> {
    val bars = parsed.rows.mapNotNull(parsed.convert)
    if (bars.isEmpty()) {
        return Outcome.Failure(AppError.DataUnavailable(code, "kline: no parsable bar"))
    }
    return Outcome.Success(KlineSeries(code = code, name = parsed.name, bars = bars))
}

/** 日线报文解析入口：交由各源的取行函数完成字段映射。 */
internal object KlineParser {
    fun parse(
        code: String,
        body: String,
        extract: (String) -> ParsedKlines?,
    ): Outcome<KlineSeries> {
        val parsed = extract(body) ?: return Outcome.Failure(AppError.DataUnavailable(code, "kline: bad json"))
        return buildSeries(code, parsed)
    }
}

/**
 * 单文件缓存：`kline.json` = `{code: {fetchedAt, name, bars[]}}`，原子写。
 *
 * 批量运行（几百上千只）不能逐只重写整个文件：内容先进内存并标脏，
 * 由 [flush] 一次性落盘；条目超过 [capacity] 时按写入顺序淘汰最旧的，避免缓存无限膨胀。
 */
class KlineCache(
    private val file: File,
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var loaded = false
    private var dirty = false
    private val entries = LinkedHashMap<String, SeriesDto>()

    fun load(code: String, now: Long, ttlMs: Long): KlineSeries? = synchronized(lock) {
        ensureLoaded()
        val cached = entries[code] ?: return null
        if (now - cached.fetchedAt > ttlMs) return null
        toSeries(code, cached)
    }

    /** 不看 TTL 的兜底读取，只在网络失败时用。 */
    fun loadAny(code: String): KlineSeries? = synchronized(lock) {
        ensureLoaded()
        entries[code]?.let { toSeries(code, it) }
    }

    fun save(series: KlineSeries, fetchedAt: Long) {
        synchronized(lock) {
            ensureLoaded()
            entries.remove(series.code)
            entries[series.code] = SeriesDto(
                fetchedAt = fetchedAt,
                name = series.name,
                bars = series.bars.map {
                    BarDto(it.date.toString(), it.open, it.close, it.high, it.low, it.volume, it.amount)
                },
            )
            while (entries.size > capacity) entries.remove(entries.keys.first())
            dirty = true
        }
    }

    /** 落盘一次；没有新内容时直接返回，避免无谓写盘。 */
    fun flush() {
        synchronized(lock) {
            if (!dirty) return
            write()
            dirty = false
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            if (!file.isFile) return@runCatching
            val dto = json.decodeFromString<CacheDto>(file.readText())
            if (dto.version == VERSION) entries.putAll(dto.series)
        }
    }

    private fun write() {
        runCatching {
            val parent = file.parentFile ?: return@runCatching
            parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(CacheDto.serializer(), CacheDto(series = entries.toMap())))
            moveAtomically(tmp, file)
        }
    }

    private fun toSeries(code: String, dto: SeriesDto): KlineSeries? {
        val bars = dto.bars.mapNotNull { bar ->
            val date = runCatching { LocalDate.parse(bar.d) }.getOrNull() ?: return@mapNotNull null
            DailyBar(date, bar.o, bar.h, bar.l, bar.c, bar.v, bar.a)
        }
        if (bars.isEmpty()) return null
        return KlineSeries(code = code, name = dto.name, bars = bars.sortedBy { it.date })
    }

    private fun moveAtomically(source: File, target: File) {
        val options = arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        try {
            Files.move(source.toPath(), target.toPath(), *options)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Serializable
    private data class CacheDto(val version: Int = VERSION, val series: Map<String, SeriesDto> = emptyMap())

    @Serializable
    private data class SeriesDto(
        val fetchedAt: Long,
        val name: String? = null,
        val bars: List<BarDto> = emptyList(),
    )

    @Serializable
    private data class BarDto(
        val d: String,
        val o: Double,
        val c: Double,
        val h: Double,
        val l: Double,
        val v: Long,
        val a: Double,
    )

    private companion object {
        const val VERSION = 1

        /**
         * 内存只留最近 1000 只（约 9 万根），够 200 只日常跑与全池的滑动窗口；
         * 全池 5565 只若全留在内存，模拟器会在中途 OOM（实机 865/5565 处 sig6 崩溃），
         * 超出的按写入顺序淘汰，需要时回读磁盘缓存。
         */
        const val DEFAULT_CAPACITY = 1000
    }
}


