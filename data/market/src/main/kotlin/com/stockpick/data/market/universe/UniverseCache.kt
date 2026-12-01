package com.stockpick.data.market.universe

import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * M7 时期的 `universe.json` 文件缓存，现在只用于**旧数据迁移**：
 *
 * 首次打开 M8 的库时，把这里已有的清单一次性灌进 SQLite，之后所有读取都走库。
 * 新代码不要再往这个文件写东西。
 */
class UniverseCache(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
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

    companion object {
        const val FILE_NAME = "universe.json"
        private const val VERSION = 1
    }
}

@Serializable
private data class CacheDto(val version: Int = 1, val scopes: Map<String, ScopeDto> = emptyMap())

@Serializable
private data class ScopeDto(val fetchedAt: Long = 0L, val entries: List<EntryDto> = emptyList())

@Serializable
private data class EntryDto(val s: String, val n: String = "")
