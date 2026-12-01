package com.stockpick.data.market.profile

import com.stockpick.domain.market.model.ProfileStats
import com.stockpick.domain.market.model.StockProfile
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 行情档案的旧文件缓存：`files/market/profiles.json`。
 *
 * M8 起档案改为落 SQLite，这里只保留两件事：**旧数据迁移**（首次建库时导入一次）
 * 与历史单测；新代码不该再读写这个文件。
 */
class ProfileCache(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    /** 一条缓存记录：名称 + 价格 + 总/流通市值 + 行业 + 抓取时间。 */
    data class Entry(
        val name: String,
        val price: Double,
        val marketCap: Double,
        val floatMarketCap: Double,
        val industry: String,
        val fetchedAt: Long,
    ) {
        fun toProfile(symbol: String) = StockProfile(
            symbol = symbol,
            name = name,
            price = price,
            marketCap = marketCap,
            floatMarketCap = floatMarketCap,
            industry = industry,
        )
    }

    data class Snapshot(val fetchedAt: Long, val entries: Map<String, Entry>)

    fun load(): Snapshot? {
        if (!file.isFile) return null
        val dto = runCatching { json.decodeFromString<CacheDto>(file.readText()) }.getOrNull() ?: return null
        if (dto.version != VERSION) return null
        val entries = dto.entries.mapValues { (_, e) ->
            Entry(e.n, e.p, e.mc, e.fc, e.ind, e.at)
        }
        return Snapshot(dto.fetchedAt, entries)
    }

    fun save(snapshot: Snapshot) {
        runCatching {
            val parent = file.parentFile ?: return@runCatching
            val dto = CacheDto(
                version = VERSION,
                fetchedAt = snapshot.fetchedAt,
                entries = snapshot.entries.mapValues { (_, e) ->
                    EntryDto(e.name, e.price, e.marketCap, e.floatMarketCap, e.industry, e.fetchedAt)
                },
            )
            parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(dto))
            moveAtomically(tmp, file)
        }
    }

    fun stats(): ProfileStats {
        val snapshot = load() ?: return ProfileStats()
        return ProfileStats(
            covered = snapshot.entries.size,
            fetchedAt = snapshot.fetchedAt,
            bytes = if (file.isFile) file.length() else 0L,
        )
    }

    fun clear() {
        runCatching { file.delete() }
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

    companion object {
        const val FILE_NAME = "profiles.json"
        private const val VERSION = 1
    }
}

@Serializable
private data class CacheDto(
    val version: Int = 1,
    val fetchedAt: Long = 0L,
    val entries: Map<String, EntryDto> = emptyMap(),
)

@Serializable
private data class EntryDto(
    val n: String = "",
    val p: Double = 0.0,
    val mc: Double = 0.0,
    val fc: Double = 0.0,
    val ind: String = "",
    val at: Long = 0L,
)
