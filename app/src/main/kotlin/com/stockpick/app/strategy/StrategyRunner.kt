package com.stockpick.app.strategy

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import com.stockpick.domain.strategy.engine.StrategyEngine
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.StrategyResult
import com.stockpick.domain.strategy.model.StrategyRules
import com.stockpick.domain.strategy.spi.KlineSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 选股运行器：把"股票池 → 日线 → 策略引擎 → 排序"串起来。
 *
 * 并发 6 路：日线单只约 100~300 ms，100 只十几秒；命中缓存后接近瞬时。
 */
class StrategyRunner(
    private val repository: ManageRepository,
    private val universe: StockUniverse,
    private val klines: KlineSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val parallel: Int = PARALLEL,
) {
    suspend fun pools(): List<StockPool> = repository.state.value.pools

    suspend fun run(poolId: String, limit: Int, onProgress: (Int, Int) -> Unit): Outcome<RunReport> {
        val snapshot = repository.state.value
        val pool = snapshot.pools.firstOrNull { it.id == poolId }
            ?: return Outcome.Failure(AppError.InvalidConfig("pool", "股票池不存在：$poolId"))
        if (!StrategyRulesBuilder.hasAnyEnabled(snapshot.strategies)) {
            return Outcome.Failure(AppError.InvalidConfig("strategy", "所有选股/买卖策略均已停用"))
        }
        val entries = resolveEntries(pool).take(limit.coerceIn(MIN_LIMIT, MAX_LIMIT))
        if (entries.isEmpty()) {
            return Outcome.Failure(AppError.InvalidConfig("pool", "股票池为空或成分未就绪"))
        }
        val rules = StrategyRulesBuilder.from(snapshot.strategies)
        val startedAt = clock()
        val ctx = AnalyzeContext(rules)
        val results = analyzeAll(entries, ctx, onProgress)
        return Outcome.Success(
            RunReport(
                results = StrategyEngine.rank(results),
                analyzed = entries.size,
                failed = ctx.failed.get(),
                failureSample = ctx.failureSample.get(),
                picked = results.count { it.passed },
                elapsedMs = clock() - startedAt,
                rulesText = StrategyRulesBuilder.describe(rules),
            ),
        )
    }

    /** 并发跑完整批，进度回调只在完成一只时触发一次。 */
    private suspend fun analyzeAll(
        entries: List<UniverseEntry>,
        ctx: AnalyzeContext,
        onProgress: (Int, Int) -> Unit,
    ): List<StrategyResult> = coroutineScope {
        val gate = Semaphore(parallel)
        val done = AtomicInteger(0)
        entries.map { entry ->
            async(Dispatchers.IO) {
                gate.withPermit { analyze(entry, ctx) }.also {
                    onProgress(done.incrementAndGet(), entries.size)
                }
            }
        }.awaitAll().filterNotNull()
    }

    /** 单只：取日线 → 计算；数据不足/网络失败只计入失败数，不中断整批。 */
    private suspend fun analyze(entry: UniverseEntry, ctx: AnalyzeContext): StrategyResult? {
        val series = when (val outcome = fetchWithRetry(entry.symbol)) {
            is Outcome.Failure -> return ctx.fail(outcome.error)
            is Outcome.Success -> outcome.data
        }
        val named = KlineSeries(entry.symbol, entry.name.ifBlank { series.name }, series.bars)
        return when (val evaluated = StrategyEngine.evaluate(named, ctx.rules)) {
            is Outcome.Success -> evaluated.data
            is Outcome.Failure -> ctx.fail(evaluated.error)
        }
    }

    /**
     * 取日线，失败重试一次。
     *
     * 腾讯接口限流时会返回 HTTP 501，隔几百毫秒再取通常就通；
     * 因此不再对单只股票直接判失败。
     */
    private suspend fun fetchWithRetry(symbol: String): Outcome<KlineSeries> {
        var last: Outcome<KlineSeries>? = null
        repeat(ATTEMPTS) { attempt ->
            val outcome = runCatching { klines.daily(symbol, KlineSource.DEFAULT_LIMIT) }
                .getOrElse { Outcome.Failure(AppError.Network("kline: ${it.message}", it)) }
            if (outcome is Outcome.Success) return outcome
            last = outcome
            if (attempt < ATTEMPTS - 1) delay(RETRY_DELAY_MS)
        }
        return last ?: Outcome.Failure(AppError.Network("kline: $symbol"))
    }

    /** 池内成分：内置池走交易所清单，自选池直接用代码（名称从全市场清单补齐）。 */
    suspend fun resolveEntries(pool: StockPool): List<UniverseEntry> = withContext(Dispatchers.IO) {
        when (pool.kind) {
            PoolKind.ALL_A -> universe.list(UniverseScope.ALL_A).entriesOrEmpty()
            PoolKind.SZ_ONLY -> universe.list(UniverseScope.SZSE).entriesOrEmpty()
            PoolKind.CUSTOM -> customEntries(pool.symbols)
        }
    }

    private suspend fun customEntries(symbols: List<String>): List<UniverseEntry> {
        val names = universe.list(UniverseScope.ALL_A).entriesOrEmpty().associate { it.symbol to it.name }
        return symbols.map { UniverseEntry(it, names[it].orEmpty()) }
    }

    private fun Outcome<List<UniverseEntry>>.entriesOrEmpty(): List<UniverseEntry> = when (this) {
        is Outcome.Success -> data
        is Outcome.Failure -> emptyList()
    }

    /** 一批运行的共享状态：规则 + 失败计数 + 首条失败原因。 */
    private class AnalyzeContext(val rules: StrategyRules) {
        val failed = AtomicInteger(0)
        val failureSample = AtomicReference<String?>(null)

        fun fail(error: AppError): StrategyResult? {
            failed.incrementAndGet()
            failureSample.compareAndSet(null, error.brief())
            return null
        }
    }

    companion object {
        const val PARALLEL = 6
        const val MIN_LIMIT = 10
        const val MAX_LIMIT = 200
        const val ATTEMPTS = 2
        const val RETRY_DELAY_MS = 500L
        private const val REASON_CHARS = 80

        private fun AppError.brief(): String = when (this) {
            is AppError.Network -> "网络：${reason.take(REASON_CHARS)}"
            is AppError.DataUnavailable -> "数据：${reason.orEmpty().take(REASON_CHARS)}"
            is AppError.InvalidConfig -> reason
            is AppError.StorageFailure -> "存储失败"
            is AppError.AlgorithmFailure -> "策略失败"
            AppError.Unauthorized -> "未授权"
            AppError.Cancelled -> "已取消"
        }
    }
}
