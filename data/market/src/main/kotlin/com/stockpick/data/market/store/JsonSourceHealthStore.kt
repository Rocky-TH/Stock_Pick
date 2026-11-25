package com.stockpick.data.market.store

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.model.FailureCounts
import com.stockpick.domain.market.model.SourceHealth
import com.stockpick.domain.market.spi.SourceHealthStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 健康数据落盘：单文件 JSON + tmp 重命名，保证崩溃时不会读到半截文件。
 *
 * 数据量：源数 × 64 个延迟样本，实际 < 2KB，为一个 2KB 文件引入 Room 不划算。
 */
class JsonSourceHealthStore(
    private val file: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val clock: () -> Long = System::currentTimeMillis,
) : SourceHealthStore {
    override suspend fun load(): List<SourceHealth> = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext emptyList()
        runCatching {
            val dto = json.decodeFromString<HealthFileDto>(file.readText())
            if (dto.version != VERSION) emptyList() else dto.sources.map { it.toDomain() }
        }.getOrDefault(emptyList())
    }

    override suspend fun save(health: Collection<SourceHealth>): Outcome<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val parent = file.parentFile
            parent?.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(
                json.encodeToString(
                    HealthFileDto(savedAtEpochMs = clock(), sources = health.map { HealthDto.from(it) }),
                ),
            )
            moveAtomically(tmp, file)
        }.fold(
            onSuccess = { Outcome.Success(Unit) },
            onFailure = { Outcome.Failure(AppError.StorageFailure("save failed: ${it.message}", it)) },
        )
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
        const val FILE_NAME = "source_health.json"

        /** 装配层入口：隐藏 Json 序列化细节，上层不必依赖 kotlinx-serialization。 */
        fun create(file: File): JsonSourceHealthStore = JsonSourceHealthStore(file)
        private const val VERSION = 1
    }
}

@Serializable
private data class HealthFileDto(
    val version: Int = 1,
    val savedAtEpochMs: Long = 0,
    val sources: List<HealthDto> = emptyList(),
)

@Serializable
private data class HealthDto(
    val id: String,
    val total: Long = 0,
    val success: Long = 0,
    val ewma: Double = 0.5,
    val consecutive: Int = 0,
    val lastSuccess: Long = 0,
    val samples: List<Long> = emptyList(),
    val timeout: Int = 0,
    val http: Int = 0,
    val parse: Int = 0,
    val empty: Int = 0,
    val unknown: Int = 0,
    val updatedAt: Long = 0,
) {
    fun toDomain(): SourceHealth = SourceHealth(
        sourceId = id,
        totalRequests = total,
        successCount = success,
        ewmaSuccessRate = ewma,
        consecutiveFailures = consecutive,
        lastSuccessEpochMs = lastSuccess,
        latencySamplesMs = samples,
        failures = FailureCounts(timeout, http, parse, empty, unknown),
        updatedAtEpochMs = updatedAt,
    )

    companion object {
        fun from(health: SourceHealth): HealthDto = HealthDto(
            id = health.sourceId,
            total = health.totalRequests,
            success = health.successCount,
            ewma = health.ewmaSuccessRate,
            consecutive = health.consecutiveFailures,
            lastSuccess = health.lastSuccessEpochMs,
            samples = health.latencySamplesMs,
            timeout = health.failures.timeout,
            http = health.failures.http,
            parse = health.failures.parse,
            empty = health.failures.empty,
            unknown = health.failures.unknown,
            updatedAt = health.updatedAtEpochMs,
        )
    }
}
