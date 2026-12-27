package com.stockpick.app.tail

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageDefaults
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.IntradaySource
import com.stockpick.domain.market.spi.StockProfileSource
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.market.spi.UniverseScope
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.spi.KlineSource
import com.stockpick.domain.strategy.tail.TailBatch
import com.stockpick.domain.strategy.tail.TailDecision
import com.stockpick.domain.strategy.tail.TailEvaluator
import com.stockpick.domain.strategy.tail.TailParams
import com.stockpick.domain.strategy.tail.TailRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * 尾盘扫描运行器：股票池 → 当日档案（涨幅/换手/量比/市值/成交额）+ 分时均价线占比 + 日线 → 尾盘结论。
 *
 * 分时段取数策略（与「已有数据不反复请求」一致）：
 * - 档案走 `snapshot(freshWithinMs = 5 分钟)`：库内 5 分钟内更新过的直接用，其余补抓；
 * - 分时走 `IntradaySource`（实现方先查库、60 秒 TTL 内不重抓）；
 * - 日线走 `KlineSource` 缓存，行数不足的票只在 online 模式下补抓。
 *
 * 「仅缓存」模式不发行情请求：档案只读库、分时不取、日线只读盘，缺的直接记失败，
 * 用来在断网或非交易时段复核上一次的结论。
 */
@Suppress("TooManyFunctions", "LongParameterList") // 运行器的共享依赖（库、清单、日线、档案、分时、时钟、并发）在构造里一次注入
class TailRunner(
    private val repository: ManageRepository,
    private val universe: StockUniverse,
    private val klines: KlineSource,
    private val profiles: StockProfileSource? = null,
    private val intraday: IntradaySource? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val parallel: Int = PARALLEL,
) {
    suspend fun pools(): List<StockPool> = repository.state.value.pools

    /**
     * 扫一遍。[poolId] 为 [TailConfig.ALL_POOLS] 时合并「参与尾盘」的自建池（去重），否则按池 id 取。
     * [limit] 为 0 表示整池；为避免 14:30 之后一次打出去几百个分时请求，
     * 单次最多 [MAX_SYMBOLS] 只，超出部分在报告里说明。
     */
    suspend fun scan(
        poolId: String,
        rules: TailRules,
        offline: Boolean = false,
        limit: Int = 0,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Outcome<TailBatch> {
        val snapshot = repository.state.value
        if (!tailEnabled(snapshot)) return Outcome.Failure(
            AppError.InvalidConfig("tail", "尾盘战法已停用：到「管理中心 → 策略」打开「启用」开关"),
        )
        val pool = resolvePool(snapshot, poolId) ?: return Outcome.Failure(
            AppError.InvalidConfig("pool", "没有可扫描的股票池：先到「我的 → 股票池」新建"),
        )
        val codes = pool.symbols.distinct().let { list -> if (limit > 0) list.take(limit) else list }.take(MAX_SYMBOLS)
        if (codes.isEmpty()) return Outcome.Failure(
            AppError.InvalidConfig("pool", "股票池为空：${pool.name}"),
        )
        val startedAt = clock()
        val names = namesOf(codes)
        val facts = factsOf(codes, offline)
        val done = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val decisions = analyzeAll(codes, names, facts, rules, offline) {
            onProgress(done.incrementAndGet(), codes.size)
        }.also { failed.set(codes.size - it.size) }.map { it.second }
        klines.flush()
        return Outcome.Success(
            TailBatch(
                decisions = decisions.sortedWith(
                    compareByDescending<TailDecision> { it.passed }.thenByDescending { it.score },
                ),
                scannedAt = startedAt,
                poolId = pool.id,
                poolName = pool.name,
                analyzed = codes.size,
                failed = failed.get(),
                elapsedMs = clock() - startedAt,
                rulesText = TailParams.describe(rules),
                offline = offline,
            ),
        )
    }

    /** 池解析：虚拟「所有股票池」只合并参与尾盘的池，与策略管理的绑定口径一致。 */
    fun resolvePool(snapshot: ManageSnapshot, poolId: String): StockPool? {
        if (poolId == TailConfig.ALL_POOLS) return mergedPool(tailPools(snapshot), snapshot)
        return snapshot.pools.firstOrNull { it.id == poolId }
    }

    /**
     * 「所有股票池」范围下真正参与尾盘扫描的池：
     * 绑了尾盘战法（`strategyIds` 含 `stg-tail`）的，或一条策略都没绑（跟随全局）的。
     * 只绑了盘中五类的池说明用户给这个池排的是盘中口径，不该被 14:35 的尾盘扫描顺手带上。
     */
    fun tailPools(snapshot: ManageSnapshot): List<StockPool> = snapshot.pools.filter {
        it.kind == PoolKind.CUSTOM &&
            (it.strategyIds.isEmpty() || ManageDefaults.STRATEGY_TAIL in it.strategyIds)
    }

    /** 尾盘战法总开关：读策略条目；老档还没有该条目时按启用处理，升级前后行为一致。 */
    fun tailEnabled(snapshot: ManageSnapshot): Boolean =
        snapshot.strategies.firstOrNull { it.category == StrategyCategory.TAIL }?.enabled ?: true

    /**
     * 合并池：只取 `CUSTOM`，按出现顺序去重。
     *
     * 名字带上参与池数——「所有股票池」下若有池没绑尾盘，扫描范围会变小，
     * 报告里必须看得出来，否则用户会以为少扫是数据丢了。
     */
    fun mergedPool(pools: List<StockPool>, snapshot: ManageSnapshot? = null): StockPool? {
        val custom = pools.filter { it.kind == PoolKind.CUSTOM }
        val symbols = custom.flatMap { it.symbols }.distinct()
        if (symbols.isEmpty()) return null
        val total = snapshot?.pools?.count { it.kind == PoolKind.CUSTOM } ?: custom.size
        val name = if (snapshot == null || total == custom.size) {
            ALL_POOLS_NAME
        } else {
            "$ALL_POOLS_NAME（参与 ${custom.size}/${total} 个池）"
        }
        return StockPool(id = TailConfig.ALL_POOLS, name = name, kind = PoolKind.CUSTOM, symbols = symbols)
    }

    /** 代码 → 名称：以本地清单为准，清单没有的用代码占位。 */
    private suspend fun namesOf(codes: List<String>): Map<String, String> =
        withContext(Dispatchers.IO) {
            when (val list = universe.list(UniverseScope.ALL_A)) {
                is Outcome.Success -> list.data.associate { it.symbol to it.name }
                is Outcome.Failure -> emptyMap()
            }
        }.let { all -> codes.associateWith { all[it].orEmpty() } }

    /**
     * 当日档案：在线模式补抓 5 分钟前的旧行，离线模式只读库。
     * 取不到档案的票仍会进判定，只是「无当日行情」被淘汰——这比整批失败更容易看懂。
     */
    private suspend fun factsOf(codes: List<String>, offline: Boolean): Map<String, StockProfile> {
        val source = profiles ?: return emptyMap()
        return runCatching {
            if (offline) source.cached(codes)
            else when (val result = source.snapshot(codes, force = false, freshWithinMs = PROFILE_FRESH_MS)) {
                is Outcome.Success -> result.data.profiles.associateBy { it.symbol }
                is Outcome.Failure -> source.cached(codes)
            }
        }.getOrDefault(emptyMap())
    }

    /** 并发跑完整批：单只失败不打断整批，返回 (代码, 结论) 便于统计失败数。 */
    private suspend fun analyzeAll(
        codes: List<String>,
        names: Map<String, String>,
        facts: Map<String, StockProfile>,
        rules: TailRules,
        offline: Boolean,
        onProgress: () -> Unit,
    ): List<Pair<String, TailDecision>> = coroutineScope {
        val gate = Semaphore(parallel)
        codes.map { code ->
            async(Dispatchers.IO) {
                gate.withPermit { analyze(code, names[code].orEmpty(), facts[code], rules, offline) }
                    .also { onProgress() }
            }
        }.awaitAll().filterNotNull()
    }

    /** 单只：日线 + 分时占比 → 判定；日线拿不到就返回 null 计入失败。 */
    private suspend fun analyze(
        code: String,
        name: String,
        profile: StockProfile?,
        rules: TailRules,
        offline: Boolean,
    ): Pair<String, TailDecision>? {
        val bars = barsOf(code, offline) ?: return null
        val ratio = if (offline) null else aboveAvgRatio(code)
        val facts = factsOf(profile, ratio)
        val decision = TailEvaluator.evaluate(code, name.ifBlank { code }, facts, bars, rules, clock())
        return code to decision
    }

    private suspend fun barsOf(code: String, offline: Boolean): List<DailyBar>? {
        if (offline) return klines.cachedOnly(code)?.bars
        return when (val outcome = runCatching { klines.daily(code, KlineSource.DEFAULT_LIMIT) }.getOrNull()) {
            is Outcome.Success -> outcome.data.bars
            else -> klines.cachedOnly(code)?.bars
        }
    }

    /** 分时「价格站在均价线上方」的时间占比；取不到分时返回 null（判定层按「不判罚」处理）。 */
    private suspend fun aboveAvgRatio(code: String): Double? {
        val source = intraday ?: return null
        val series = when (val outcome = runCatching { source.series(code) }.getOrNull()) {
            is Outcome.Success -> outcome.data
            else -> return null
        }
        val points = series.points.filter { it.avgPrice > 0.0 }
        if (points.isEmpty()) return null
        return points.count { it.price >= it.avgPrice }.toDouble() / points.size
    }

    companion object {
        const val PARALLEL = 4
        const val MAX_SYMBOLS = 60
        const val PROFILE_FRESH_MS = 5 * 60 * 1000L

        /** 「所有股票池」范围的展示名，与选股页同一个叫法。 */
        const val ALL_POOLS_NAME = "所有股票池"
    }
}
