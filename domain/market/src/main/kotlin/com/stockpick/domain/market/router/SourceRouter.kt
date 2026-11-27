package com.stockpick.domain.market.router

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.model.AttemptOutcome
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.model.FailureKind
import com.stockpick.domain.market.model.SourceHealth
import com.stockpick.domain.market.model.SourceScore
import com.stockpick.domain.market.repository.ChangeReason
import com.stockpick.domain.market.repository.MarketRepository
import com.stockpick.domain.market.repository.QuoteBatch
import com.stockpick.domain.market.repository.SourceChangeEvent
import com.stockpick.domain.market.scoring.HealthRecorder
import com.stockpick.domain.market.scoring.SourceScorer
import com.stockpick.domain.market.selection.ElectionConfig
import com.stockpick.domain.market.selection.ElectionRequest
import com.stockpick.domain.market.selection.ElectionResult
import com.stockpick.domain.market.selection.ExcludedSource
import com.stockpick.domain.market.selection.SourceElectionPolicy
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.SourceHealthStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 路由器参数：重算与落盘节流，避免每个请求都打分写盘。 */
data class RouterConfig(
    val requiredCapabilities: Set<Capability> = setOf(Capability.SNAPSHOT, Capability.BATCH),
    val rescoreEveryRequests: Int = 20,
    val rescoreIntervalMs: Long = 60_000,
    val persistIntervalMs: Long = 300_000,
    val maxCodesPerRequest: Int = 50,
) {
    init {
        require(rescoreEveryRequests > 0) { "rescoreEveryRequests must be positive" }
        require(rescoreIntervalMs > 0) { "rescoreIntervalMs must be positive" }
        require(persistIntervalMs > 0) { "persistIntervalMs must be positive" }
        require(maxCodesPerRequest > 0) { "maxCodesPerRequest must be positive" }
    }
}

/** 路由器依赖集合，避免构造函数参数无限膨胀。 */
data class RouterDependencies(
    val sources: List<MarketDataSource>,
    val recorder: HealthRecorder,
    val scorer: SourceScorer,
    val store: SourceHealthStore,
    val clock: () -> Long,
)

/**
 * 行情路由器：启动选源 + 请求期降级 + 定期重打分。
 *
 * 并发模型：所有状态读写串行在一把 [Mutex] 内；事件用 `tryEmit` 发送，
 * 避免在锁内挂起。`currentId` 单独用 `@Volatile` 暴露给读线程。
 */
@Suppress("TooManyFunctions") // 协调者角色：选源/取数/降级/打分/落盘编排都集中在此，拆开只会增加跳转成本
class SourceRouter(
    private val deps: RouterDependencies,
    private val config: RouterConfig = RouterConfig(),
    private val policy: SourceElectionPolicy = SourceElectionPolicy(ElectionConfig()),
) : MarketRepository {
    private val mutex = Mutex()
    private val health: MutableMap<String, SourceHealth> = mutableMapOf()
    private var chain: List<MarketDataSource> = emptyList()
    private var requestsSinceRescore = 0
    private var lastRescoreAt = 0L
    private var lastPersistAt = 0L
    private var lastElection: ElectionResult? = null
    private var extraSources: List<MarketDataSource> = emptyList()
    private var disabledIds: Set<String> = emptySet()
    private var pinnedId: String? = null
    private val events = MutableSharedFlow<SourceChangeEvent>(extraBufferCapacity = EVENT_BUFFER)

    @Volatile
    private var currentId: String? = null

    override val sourceEvents: Flow<SourceChangeEvent> = events.asSharedFlow()

    override fun currentSourceId(): String? = currentId

    /** 最近一次选源结果，供设置页/状态条展示排名与剔除原因。 */
    fun lastSelection(): ElectionResult? = lastElection

    /** 诊断用：当前各源健康快照（样本数、EWMA 成功率、p95 延迟）。 */
    suspend fun healthSnapshot(): List<SourceHealth> = mutex.withLock { health.values.toList() }

    /** 诊断用：立即重算并返回最新选源结果，不等 20 次/60s 的节流阈值。 */
    suspend fun rescoreNow(): Outcome<ElectionResult> = mutex.withLock {
        if (health.isEmpty()) return@withLock bootstrapLocked()
        rescoreLocked(deps.clock())
        val election = lastElection ?: return@withLock bootstrapLocked()
        Outcome.Success(election)
    }

    /** 启动选源：读历史分数 → 打分 → 选出首选与降级链。 */
    suspend fun bootstrap(): Outcome<ElectionResult> = mutex.withLock { bootstrapLocked() }

    override suspend fun quotes(codes: List<String>): Outcome<QuoteBatch> {
        val invalid = when {
            codes.isEmpty() -> AppError.InvalidConfig("codes", "code list is empty")
            codes.size > config.maxCodesPerRequest ->
                AppError.InvalidConfig("codes", "too many codes: ${codes.size}")
            else -> null
        }
        if (invalid != null) return Outcome.Failure(invalid)
        return mutex.withLock { fetchLocked(codes) }
    }

    /** 强制落盘（应用退到后台时调用）。 */
    suspend fun flush(): Outcome<Unit> = mutex.withLock { persistLocked() }

    /** 设置管理页的"禁用源 + 钉选源"，立即生效并重算（手动模式失败时仍按链降级）。 */
    suspend fun setSelectionOverride(
        disabledSourceIds: Set<String>,
        pinnedSourceId: String?,
    ): Outcome<ElectionResult> = mutex.withLock {
        disabledIds = disabledSourceIds
        pinnedId = pinnedSourceId?.takeIf { it.isNotBlank() }
        reelectLocked()
    }

    /** 注册运行期新增的自定义源（用户添加的数据源），下一轮选源即参与打分。 */
    suspend fun setExtraSources(sources: List<MarketDataSource>): Outcome<ElectionResult> = mutex.withLock {
        extraSources = sources
        sources.forEach { health.putIfAbsent(it.descriptor.id, SourceHealth(it.descriptor.id)) }
        reelectLocked()
    }

    private suspend fun reelectLocked(): Outcome<ElectionResult> {
        if (chain.isEmpty()) return bootstrapLocked()
        rescoreLocked(deps.clock())
        val election = lastElection ?: return bootstrapLocked()
        return Outcome.Success(election)
    }

    private suspend fun bootstrapLocked(): Outcome<ElectionResult> {
        val now = deps.clock()
        val loaded = runCatching { deps.store.load() }.getOrDefault(emptyList())
        (deps.sources + extraSources).forEach { source ->
            val id = source.descriptor.id
            health[id] = loaded.firstOrNull { it.sourceId == id } ?: SourceHealth(sourceId = id)
        }
        val election = electLocked(now)
        requestsSinceRescore = 0
        lastRescoreAt = now
        lastPersistAt = now
        val primary = election.primary ?: return Outcome.Failure(
            AppError.DataUnavailable(null, "no usable source: ${describe(election)}"),
        )
        emit(SourceChangeEvent(primary.sourceId, null, ChangeReason.BOOTSTRAP, now))
        return Outcome.Success(election)
    }

    private suspend fun fetchLocked(codes: List<String>): Outcome<QuoteBatch> {
        if (chain.isEmpty()) bootstrapLocked()
        if (chain.isEmpty()) return Outcome.Failure(AppError.DataUnavailable(null, "no usable source"))
        val errors = mutableListOf<String>()
        var attempts = 0
        for (source in chain) {
            attempts++
            val startedAt = deps.clock()
            val result = source.snapshot(codes)
            val elapsed = (deps.clock() - startedAt).coerceAtLeast(0)
            when (result) {
                is Outcome.Success -> if (result.data.isEmpty()) {
                    errors += "${source.descriptor.id}: empty batch"
                    recordFailure(source, FailureKind.EMPTY)
                } else {
                    return onSuccess(source, AttemptPayload(codes, result.data, elapsed, attempts))
                }
                is Outcome.Failure -> {
                    errors += "${source.descriptor.id}: ${result.error}"
                    recordFailure(source, classify(result.error))
                }
            }
        }
        afterAttempt()
        return Outcome.Failure(AppError.DataUnavailable(null, "all sources failed: ${errors.joinToString("; ")}"))
    }

    private suspend fun onSuccess(source: MarketDataSource, payload: AttemptPayload): Outcome<QuoteBatch> {
        val now = deps.clock()
        val id = source.descriptor.id
        health[id] = deps.recorder.record(health.getValue(id), AttemptOutcome.Success(payload.elapsedMs))
        val previous = currentId
        if (previous != null && previous != id) {
            emit(SourceChangeEvent(id, previous, ChangeReason.FAILOVER, now))
        }
        currentId = id
        afterAttempt()
        return Outcome.Success(
            QuoteBatch(payload.codes, payload.quotes, id, payload.elapsedMs, payload.attempt),
        )
    }

    private fun recordFailure(source: MarketDataSource, kind: FailureKind) {
        val id = source.descriptor.id
        health[id] = deps.recorder.record(health.getValue(id), AttemptOutcome.Failure(kind))
    }

    private fun classify(error: AppError): FailureKind = when (error) {
        is AppError.Network -> if (error.reason.contains("timeout", ignoreCase = true)) {
            FailureKind.TIMEOUT
        } else {
            FailureKind.HTTP
        }
        is AppError.DataUnavailable -> FailureKind.PARSE
        else -> FailureKind.UNKNOWN
    }

    private suspend fun afterAttempt() {
        requestsSinceRescore++
        val now = deps.clock()
        val needRescore = requestsSinceRescore >= config.rescoreEveryRequests ||
            now - lastRescoreAt >= config.rescoreIntervalMs
        if (needRescore) rescoreLocked(now)
        if (now - lastPersistAt >= config.persistIntervalMs) persistLocked()
    }

    private fun rescoreLocked(now: Long) {
        val previous = currentId
        val election = electLocked(now)
        if (previous != null && election.primary != null && previous != election.primary.sourceId) {
            emit(SourceChangeEvent(election.primary.sourceId, previous, ChangeReason.SCORE_REORDER, now))
        }
        requestsSinceRescore = 0
        lastRescoreAt = now
    }

    private fun electLocked(now: Long): ElectionResult {
        val all = deps.sources + extraSources
        val disabled = all.filter { it.descriptor.id in disabledIds }
            .map { ExcludedSource(it.descriptor.id, "disabled by user") }
        val ready = all.filter { it.isReady && it.descriptor.id !in disabledIds }
        val scores = ready.map { source ->
            deps.scorer.score(source.descriptor, health[source.descriptor.id] ?: SourceHealth(source.descriptor.id))
        }
        val base = policy.elect(ElectionRequest(scores, config.requiredCapabilities, now, pinnedId))
        val notReady = all.filter { !it.isReady && it.descriptor.id !in disabledIds }
            .map { ExcludedSource(it.descriptor.id, "credentials not configured") }
        val extraExcluded = disabled + notReady
        val election = if (extraExcluded.isEmpty()) base else base.copy(excluded = base.excluded + extraExcluded)
        chain = election.chain.mapNotNull { score -> ready.firstOrNull { it.descriptor.id == score.sourceId } }
        currentId = election.primary?.sourceId
        lastElection = election
        return election
    }

    private suspend fun persistLocked(): Outcome<Unit> {
        lastPersistAt = deps.clock()
        return deps.store.save(health.values.toList())
    }

    private fun describe(election: ElectionResult): String =
        election.excluded.joinToString { "${it.sourceId}=${it.reason}" }

    private fun emit(event: SourceChangeEvent) {
        events.tryEmit(event)
    }

    private data class AttemptPayload(
        val codes: List<String>,
        val quotes: List<Quote>,
        val elapsedMs: Long,
        val attempt: Int,
    )

    private companion object {
        const val EVENT_BUFFER = 32
    }
}


