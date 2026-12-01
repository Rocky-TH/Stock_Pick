package com.stockpick.data.market.kline

import com.stockpick.domain.strategy.model.CacheStats
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * 交易数据缓存：一只票一个文件，落在 `files/market/bars/` 下。
 *
 * 之前是单文件 `kline.json` + 内存 1000 只上限：全池 5565 只在模拟器上会中途 OOM，
 * 超出的又被淘汰，等于"跑完一次全池什么都没留下"。改成按代码落盘后：
 *
 * - 磁盘可以放满全池（约 5565 个小文件、每只 90 根日线，40 MB 量级）；
 * - 内存只留最近 [memoryCapacity] 只做 LRU，跑全池时不会被对象数压垮；
 * - 统计与索引走一个 `index.json`，页面读统计不必遍历 5000 多个文件。
 */
@Suppress("TooManyFunctions") // 缓存门面：读写、统计、清空、索引与序列化 DTO 都在这一个类里，拆开反而更绕
class KlineCache(
    private val dir: File,
    private val memoryCapacity: Int = DEFAULT_MEMORY_CAPACITY,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val memory = object : LinkedHashMap<String, KlineSeries>(DEFAULT_MEMORY_CAPACITY, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, KlineSeries>?): Boolean =
            size > memoryCapacity
    }
    private val meta = LinkedHashMap<String, MetaDto>()
    private var loaded = false
    private var dirtyIndex = false
    private var hits = 0
    private var misses = 0

    /** 命中且未过期返回日线；过期或缺失返回 null，并把未命中计数加一。 */
    fun load(code: String, now: Long, ttlMs: Long): KlineSeries? = synchronized(lock) {
        val series = read(code)
        val savedAt = entryMeta(code)?.savedAt
        if (series == null || savedAt == null || now - savedAt > ttlMs) {
            misses++
            return null
        }
        hits++
        series
    }

    /** 不看 TTL 的兜底读取，只在网络失败时用；命中同样计入 [CacheStats.hits]。 */
    fun loadAny(code: String): KlineSeries? = synchronized(lock) {
        val series = read(code)
        if (series != null) hits++
        series
    }

    fun save(series: KlineSeries, fetchedAt: Long) {
        synchronized(lock) {
            ensureLoaded()
            val target = fileOf(series.code)
            val bytes = runCatching {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(json.encodeToString(FileDto.serializer(), FileDto.of(series, fetchedAt)))
                moveAtomically(tmp, target)
                target.length()
            }.getOrElse { return }
            memory[series.code] = series
            meta[series.code] = MetaDto(series.last?.date?.toString(), fetchedAt, bytes)
            dirtyIndex = true
        }
    }

    /** 一批跑完统一写索引；没新内容就不写盘。 */
    fun flush() {
        synchronized(lock) {
            if (!dirtyIndex) return
            writeIndex()
            dirtyIndex = false
        }
    }

    fun stats(): CacheStats = synchronized(lock) {
        ensureLoaded()
        CacheStats(
            entries = meta.size,
            lastDate = meta.values.mapNotNull { it.lastDate }.maxOrNull(),
            bytes = meta.values.sumOf { it.bytes },
            hits = hits,
            misses = misses,
        )
    }

    /** 清空磁盘缓存：下次运行会重新补抓。 */
    fun clear() {
        synchronized(lock) {
            runCatching {
                dir.listFiles()?.forEach { it.delete() }
                indexFile().delete()
            }
            memory.clear()
            meta.clear()
            dirtyIndex = false
        }
    }

    /** 只读内存/磁盘，不重复走 JSON 解码。 */
    private fun read(code: String): KlineSeries? {
        memory[code]?.let { return it }
        ensureLoaded()
        val file = fileOf(code)
        if (!file.isFile) return null
        val dto = runCatching { json.decodeFromString<FileDto>(file.readText()) }.getOrNull() ?: return null
        val series = dto.toSeries(code) ?: return null
        memory[code] = series
        return series
    }

    private fun entryMeta(code: String): MetaDto? {
        ensureLoaded()
        return meta[code]
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            val file = indexFile()
            if (!file.isFile) return@runCatching
            val dto = json.decodeFromString<IndexDto>(file.readText())
            if (dto.version == VERSION) meta.putAll(dto.entries)
        }
    }

    private fun writeIndex() {
        runCatching {
            val target = indexFile()
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(json.encodeToString(IndexDto.serializer(), IndexDto(entries = meta.toMap())))
            moveAtomically(tmp, target)
        }
    }

    private fun fileOf(code: String): File = File(dir, "${code.replace(':', '_')}.json")

    private fun indexFile(): File = File(dir, INDEX_FILE)

    private fun moveAtomically(source: File, target: File) {
        val options = arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        try {
            Files.move(source.toPath(), target.toPath(), *options)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Serializable
    private data class IndexDto(val version: Int = VERSION, val entries: Map<String, MetaDto> = emptyMap())

    @Serializable
    private data class MetaDto(
        val lastDate: String? = null,
        val savedAt: Long = 0L,
        val bytes: Long = 0L,
    )

    @Serializable
    private data class FileDto(
        val version: Int = VERSION,
        val fetchedAt: Long,
        val name: String? = null,
        val bars: List<BarDto> = emptyList(),
    ) {
        fun toSeries(code: String): KlineSeries? {
            val parsed = bars.mapNotNull { bar ->
                val date = runCatching { LocalDate.parse(bar.d) }.getOrNull() ?: return@mapNotNull null
                DailyBar(date, bar.o, bar.h, bar.l, bar.c, bar.v, bar.a)
            }
            if (parsed.isEmpty()) return null
            return KlineSeries(code = code, name = name, bars = parsed.sortedBy { it.date })
        }

        companion object {
            fun of(series: KlineSeries, fetchedAt: Long) = FileDto(
                fetchedAt = fetchedAt,
                name = series.name,
                bars = series.bars.map {
                    BarDto(it.date.toString(), it.open, it.close, it.high, it.low, it.volume, it.amount)
                },
            )
        }
    }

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
        const val INDEX_FILE = "index.json"

        /** LinkedHashMap 的装载因子，默认值抽出命名以免过 MagicNumber。 */
        const val LOAD_FACTOR = 0.75f

        /** 内存只留最近 300 只（约 2.7 万根）：够 200 只日常跑，全池靠磁盘回读。 */
        const val DEFAULT_MEMORY_CAPACITY = 300
    }
}
