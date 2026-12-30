package com.stockpick.data.manage.store

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.CustomSourceSpec
import com.stockpick.domain.manage.model.Holding
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.core.model.SourceProtocol
import com.stockpick.domain.manage.model.SourceMode
import com.stockpick.domain.manage.model.SourceSettings
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.manage.spi.ManageStore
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
 * 管理配置落盘：单文件 `manage.json`，tmp + 原子替换。
 *
 * 三块配置共用一份快照，避免数据源、股票池、策略各写各的导致半套配置生效。
 */
class JsonManageStore(
    private val file: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : ManageStore {
    override suspend fun load(): ManageSnapshot? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        runCatching {
            val dto = json.decodeFromString<ManageFileDto>(file.readText())
            dto.takeIf { it.version in LEGACY_FILE_VERSION..FILE_VERSION }?.toDomain()
        }.getOrNull()
    }

    override suspend fun save(snapshot: ManageSnapshot): Outcome<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val parent = file.parentFile
            parent?.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(ManageFileDto.from(snapshot)))
            moveAtomically(tmp, file)
        }.fold(
            onSuccess = { Outcome.Success(Unit) },
            onFailure = { Outcome.Failure(AppError.StorageFailure("save manage failed: ${it.message}", it)) },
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
        const val FILE_NAME = "manage.json"

        fun create(file: File): JsonManageStore = JsonManageStore(file)
    }
}

/** v1 没有持仓字段，读入时按空持仓处理；v2 起带 holdings。 */
private const val FILE_VERSION = 2
private const val LEGACY_FILE_VERSION = 1

@Serializable
private data class ManageFileDto(
    val version: Int = FILE_VERSION,
    val source: SourceDto = SourceDto(),
    val pools: List<PoolDto> = emptyList(),
    val strategies: List<StrategyDto> = emptyList(),
    val holdings: List<HoldingDto> = emptyList(),
) {
    fun toDomain(): ManageSnapshot = ManageSnapshot(
        source = source.toDomain(),
        pools = pools.map { it.toDomain() },
        strategies = strategies.map { it.toDomain() },
        holdings = holdings.mapNotNull { it.toDomain() },
    )

    companion object {
        fun from(snapshot: ManageSnapshot): ManageFileDto = ManageFileDto(
            source = SourceDto.from(snapshot.source),
            pools = snapshot.pools.map { PoolDto.from(it) },
            strategies = snapshot.strategies.map { StrategyDto.from(it) },
            holdings = snapshot.holdings.map { HoldingDto.from(it) },
        )
    }
}

@Serializable
private data class HoldingDto(
    val symbol: String,
    val cost: Double,
    val openedAt: Long,
) {
    fun toDomain(): Holding? = runCatching { Holding(symbol, cost, openedAt) }.getOrNull()

    companion object {
        fun from(holding: Holding): HoldingDto = HoldingDto(holding.symbol, holding.costPrice, holding.openedAt)
    }
}

@Serializable
private data class SourceDto(
    val mode: String = SourceMode.AUTO.name,
    val pinned: String? = null,
    val disabled: Set<String> = emptySet(),
    val custom: List<CustomDto> = emptyList(),
) {
    fun toDomain(): SourceSettings = SourceSettings(
        mode = runCatching { SourceMode.valueOf(mode) }.getOrDefault(SourceMode.AUTO),
        pinnedSourceId = pinned,
        disabledSourceIds = disabled,
        customSources = custom.map { it.toDomain() },
    )

    companion object {
        fun from(settings: SourceSettings): SourceDto = SourceDto(
            mode = settings.mode.name,
            pinned = settings.pinnedSourceId,
            disabled = settings.disabledSourceIds,
            custom = settings.customSources.map { CustomDto.from(it) },
        )
    }
}

@Serializable
private data class CustomDto(
    val id: String,
    val name: String,
    val url: String,
    val prior: Double,
    val protocol: String = SourceProtocol.TENCENT_TEXT.name,
) {
    fun toDomain(): CustomSourceSpec = CustomSourceSpec(
        id = id,
        displayName = name,
        urlTemplate = url,
        priorScore = prior,
        protocol = runCatching { SourceProtocol.valueOf(protocol) }.getOrDefault(SourceProtocol.TENCENT_TEXT),
    )

    companion object {
        fun from(spec: CustomSourceSpec): CustomDto = CustomDto(
            id = spec.id,
            name = spec.displayName,
            url = spec.urlTemplate,
            prior = spec.priorScore,
            protocol = spec.protocol.name,
        )
    }
}

@Serializable
private data class PoolDto(
    val id: String,
    val name: String,
    val kind: String,
    val symbols: List<String> = emptyList(),
    val builtIn: Boolean = false,
    /** M11 新增；老文件没有这个键时按 true 读，保持升级前行为。 */
    val keepLocalData: Boolean = true,
    /** M25 新增：该池绑定的策略 id；老文件没有这个键时为空，表示跟随全局。 */
    val strategies: List<String> = emptyList(),
) {
    fun toDomain(): StockPool = StockPool(
        id = id,
        name = name,
        kind = runCatching { PoolKind.valueOf(kind) }.getOrDefault(PoolKind.CUSTOM),
        symbols = symbols,
        builtIn = builtIn,
        keepLocalData = keepLocalData,
        strategyIds = strategies,
    )

    companion object {
        fun from(pool: StockPool): PoolDto = PoolDto(
            id = pool.id,
            name = pool.name,
            kind = pool.kind.name,
            symbols = pool.symbols,
            builtIn = pool.builtIn,
            keepLocalData = pool.keepLocalData,
            strategies = pool.strategyIds,
        )
    }
}

@Serializable
private data class StrategyDto(
    val id: String,
    val category: String,
    val name: String,
    val enabled: Boolean = true,
    val params: Map<String, String> = emptyMap(),
    val builtIn: Boolean = false,
    val symbols: List<String> = emptyList(),
) {
    fun toDomain(): StrategyItem = StrategyItem(
        id = id,
        category = runCatching { StrategyCategory.valueOf(category) }.getOrDefault(StrategyCategory.PICK),
        name = name,
        enabled = enabled,
        params = params,
        builtIn = builtIn,
        symbols = symbols,
    )

    companion object {
        fun from(item: StrategyItem): StrategyDto =
            StrategyDto(item.id, item.category.name, item.name, item.enabled, item.params, item.builtIn, item.symbols)
    }
}
