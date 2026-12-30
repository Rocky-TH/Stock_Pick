package com.stockpick.app.strategy

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.spi.StockProfileSource
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import com.stockpick.domain.strategy.engine.HintEvaluator
import com.stockpick.domain.strategy.engine.StrategyEngine
import com.stockpick.domain.strategy.model.CacheStats
import com.stockpick.domain.strategy.model.IndexFacts
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.MarketRegime
import com.stockpick.domain.strategy.model.QuoteFacts
import com.stockpick.domain.strategy.model.RuleSpec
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 选股运行器：把"股票池 → 日线 → 策略引擎 → 排序"串起来。
 *
 * 并发 6 路：日线单只约 100~300 ms，100 只十几秒；命中缓存后接近瞬时。
 */
@Suppress("TooManyFunctions", "LongParameterList") // 运行器的共享状态（库、清单、日线、档案、时钟、并发）就该在构造里一次注入
class StrategyRunner(
    private val repository: ManageRepository,
    private val universe: StockUniverse,
    private val klines: KlineSource,
    /** 换手率 / PE / PB 只在条件筛选用到时才读，且只读库、不联网；为空表示没有档案源。 */
    private val profiles: StockProfileSource? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val parallel: Int = PARALLEL,
) {
    suspend fun pools(): List<StockPool> = repository.state.value.pools

    /**
     * 把选股页的「所有股票池」当成一个虚拟池：只合并自建池的代码（内置范围池不参与），
     * 去重后按池出现顺序排列，池名统一叫「所有股票池」。
     *
     * 没建过任何自建池时返回 null，由调用方给出「还没有股票池」的提示。
     */
    fun mergedPool(pools: List<StockPool>): StockPool? {
        val symbols = pools.filter { it.kind == PoolKind.CUSTOM }
            .flatMap { it.symbols }
            .distinct()
        if (symbols.isEmpty()) return null
        return StockPool(id = ALL_POOLS_ID, name = ALL_POOLS_NAME, kind = PoolKind.CUSTOM, symbols = symbols)
    }

    /**
     * 跑一批选股。[limit] 为 0 表示跑整池（全 A 约 5565 只），否则钳在 10..200。
     * [offline] 为 true 时只用本地缓存日线，不发任何行情请求（缓存没覆盖的票计入失败）。
     *
     * [poolId] 传 [ALL_POOLS_ID] 时按**各池绑定的策略分别跑**：每个池一套规则、一批进度，
     * 结果合并后由 [RunReport.groups] 给出分池结论；总量仍受 [limit] 约束（按池顺序累加）。
     */
    @Suppress("LongParameterList", "LongMethod") // 入口签名固定：池、条数、是否离线、进度回调；流程是"分批→逐批跑→合并结论"
    suspend fun run(
        poolId: String,
        limit: Int,
        offline: Boolean = false,
        onProgress: (Int, Int) -> Unit,
    ): Outcome<RunReport> {
        val snapshot = repository.state.value
        val batches = when (val planned = planBatches(snapshot, poolId, limit)) {
            is Outcome.Success -> planned.data
            is Outcome.Failure -> return planned
        }
        val total = batches.sumOf { it.entries.size }
        val costs = snapshot.holdings.associate { it.symbol to it.costPrice }
        val before = klines.stats()
        val startedAt = clock()
        val tally = FailureTally()
        val counter = AtomicInteger(0)
        val results = mutableListOf<StrategyResult>()
        val groups = mutableListOf<RunGroup>()
        // 指数快照只取一次：个股模式策略的「环境档」条件与结果页的大盘环境行共用同一份日线
        val regime = regimeOf(offline)
        val index = regime?.indexFacts()
        for (batch in batches) {
            val facts = factsOf(batch.entries.map { it.symbol }, batch.rules, batch.hasScoped)
            val ctx = AnalyzeContext(batch, batch.rules, costs, facts, batch.specs, tally, index)
            val part = analyzeAll(batch.entries, ctx, offline, total, counter, onProgress)
            results += part
            groups += batch.reportOf(part)
        }
        val after = flushStats()
        return Outcome.Success(
            RunReport(
                regime = regime,
                results = StrategyEngine.rank(results).stripStrategyBars(),
                analyzed = total,
                failed = tally.count(),
                failureSample = tally.sampleText(),
                failureBreakdown = tally.breakdown(),
                picked = results.count { it.passed },
                elapsedMs = clock() - startedAt,
                rulesText = summarize(batches),
                poolName = if (batches.size == 1) batches.first().pool.name else ALL_POOLS_NAME,
                heldCount = results.count { it.costPrice != null },
                fullPool = limit <= 0,
                filtered = results.count { it.filterNote != null },
                cacheHits = (after.hits - before.hits).coerceAtLeast(0),
                fetched = (after.misses - before.misses).coerceAtLeast(0),
                offline = offline,
                groups = groups,
            ),
        )
    }

    /**
     * 把池 id 拆成"每池一批"：单池一批；「所有股票池」按自建池顺序各一批。
     *
     * 每批各自带上该池的有效策略与编译好的规则——这是"不同池跑不同策略"的落点。
     * [limit] 是本次总量上限，按池顺序累减，避免多池时总只数失控。
     */
    private suspend fun planBatches(
        snapshot: ManageSnapshot,
        poolId: String,
        limit: Int,
    ): Outcome<List<PoolBatch>> {
        val pools = if (poolId == ALL_POOLS_ID) {
            snapshot.pools.filter { it.kind == PoolKind.CUSTOM && it.symbols.isNotEmpty() }
        } else {
            val one = snapshot.pools.firstOrNull { it.id == poolId }
                ?: return Outcome.Failure(AppError.InvalidConfig("pool", "股票池不存在：$poolId"))
            listOf(one)
        }
        if (pools.isEmpty()) {
            return Outcome.Failure(
                AppError.InvalidConfig("pool", "还没有自建股票池：先到「我的 → 股票池」新建并添加股票"),
            )
        }
        val out = mutableListOf<PoolBatch>()
        var budget = if (limit <= 0) Int.MAX_VALUE else limit.coerceIn(MIN_LIMIT, MAX_LIMIT)
        for (pool in pools) {
            val entries = resolveEntries(pool).take(budget)
            if (entries.isEmpty()) continue
            budget -= entries.size
            val strategies = StrategyRulesBuilder.effective(snapshot.strategies, pool)
            out += PoolBatch(
                pool = pool,
                entries = entries,
                strategies = strategies,
                rules = StrategyRulesBuilder.from(strategies),
                specs = StrategyRulesBuilder.hintSpecs(strategies),
            )
            if (budget <= 0) break
        }
        if (out.isEmpty()) return emptyPoolFailure()
        if (out.none { StrategyRulesBuilder.hasAnyEnabled(it.strategies) }) {
            return Outcome.Failure(AppError.InvalidConfig("strategy", "所有选股/买卖策略均已停用"))
        }
        return Outcome.Success(out)
    }

    /** 结果页顶部的一句话：单池给规则明细；多池给"各池用了什么"的清单。 */
    private fun summarize(batches: List<PoolBatch>): String {
        val single = batches.singleOrNull()
        if (single != null) return StrategyRulesBuilder.describe(single.rules)
        val detail = batches.joinToString(" · ") {
            "${it.pool.name}（${StrategyRulesBuilder.bindingSummary(it.strategies, it.pool)}）"
        }
        return "按池绑定分别运行：$detail"
    }

    /** 缓存统计：覆盖只数、最新交易日、占用字节，给管理页的缓存卡片用。 */
    fun cacheStats(): CacheStats = klines.stats()

    /**
     * 大盘环境：取沪深300 近 40 根日线判 MA20 上下，只发一条请求、失败一次就放弃。
     *
     * 这是一行「提示」而不是「闸门」：取不到（离线、源全挂）就返回 null，结果页不显示，
     * 绝不因为指数取不到而让整池选股失败。离线模式只读缓存，避免偷偷联网。
     */
    private suspend fun regimeOf(offline: Boolean): MarketRegime? {
        val series = runCatching {
            if (offline) {
                klines.cachedOnly(MarketRegime.DEFAULT_INDEX)
            } else {
                (klines.daily(MarketRegime.DEFAULT_INDEX, REGIME_BARS) as? Outcome.Success)?.data
            }
        }.getOrNull() ?: return null
        return MarketRegime.of(series.bars)
    }

    /** 落盘后取一次统计：命中/新抓的差值靠前后两次 stats 相减，必须先把本批写回。 */
    private suspend fun flushStats(): CacheStats {
        klines.flush()
        return klines.stats()
    }

    /** 清空本地日线缓存。 */
    suspend fun clearCache() {
        klines.clearCache()
        klines.flush()
    }

    /** 详情页按需补日线：命中缓存后是毫秒级，不必把 5565 只的 K 线全留在内存里。 */
    suspend fun barsOf(code: String): List<DailyBar> =
        (klines.daily(code, KlineSource.DEFAULT_LIMIT) as? Outcome.Success)?.data?.bars.orEmpty()

    private fun List<UniverseEntry>.applyLimit(limit: Int): List<UniverseEntry> =
        if (limit <= 0) this else take(limit.coerceIn(MIN_LIMIT, MAX_LIMIT))

    /** 并发跑完整批，进度回调只在完成一只时触发一次（跨池共享计数与总数）。 */
    @Suppress("LongParameterList") // 内部编排：入口、上下文、离线开关、总量、计数器、进度回调
    private suspend fun analyzeAll(
        entries: List<UniverseEntry>,
        ctx: AnalyzeContext,
        offline: Boolean,
        total: Int,
        counter: AtomicInteger,
        onProgress: (Int, Int) -> Unit,
    ): List<StrategyResult> = coroutineScope {
        val gate = Semaphore(parallel)
        entries.map { entry ->
            async(Dispatchers.IO) {
                gate.withPermit { analyze(entry, ctx, offline) }.also {
                    onProgress(counter.incrementAndGet(), total)
                }
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * 单只：取日线 → 计算；数据不足/网络失败只计入失败数，不中断整批。
     */
    @Suppress("LongParameterList") // 单只分析：标的、批量上下文、离线开关
    private suspend fun analyze(entry: UniverseEntry, ctx: AnalyzeContext, offline: Boolean): StrategyResult? {
        val series = if (offline) {
            klines.cachedOnly(entry.symbol) ?: return ctx.fail(
                AppError.DataUnavailable(entry.symbol, "缓存未覆盖"),
            )
        } else {
            when (val outcome = fetchWithRetry(entry.symbol)) {
                is Outcome.Failure -> return ctx.fail(outcome.error)
                is Outcome.Success -> outcome.data
            }
        }
        val named = KlineSeries(entry.symbol, entry.name.ifBlank { series.name }, series.bars)
        val facts = ctx.facts[entry.symbol] ?: QuoteFacts()
        val cost = ctx.costs[entry.symbol]
        // 个股专属策略在这里生效：这只票若命中某条专属策略，就换用它那套规则与提示清单，
        // 编译结果按代码缓存在本批上下文里，一只只算一次。
        val rules = ctx.rulesOf(entry.symbol)
        val specs = ctx.specsOf(entry.symbol)
        return when (val evaluated = StrategyEngine.evaluate(named, rules, cost, facts, ctx.index)) {
            is Outcome.Success -> evaluated.data.copy(
                hints = HintEvaluator.build(named, specs, cost, facts, ctx.index),
            )
            is Outcome.Failure -> ctx.fail(evaluated.error)
        }
    }

    /**
     * 条件筛选用到换手率/PE/PB 时才读档案库，且一次批量读完。
     *
     * 读库失败（库损坏、代码非法）不让整批报废：缺失按 [QuoteFacts] 的空值处理，
     * 由过滤器给出「换手率缺失」之类的理由，用户能看见是数据问题而不是策略问题。
     */
    private suspend fun factsOf(
        codes: List<String>,
        rules: StrategyRules,
        scoped: Boolean = false,
    ): Map<String, QuoteFacts> {
        val filter = rules.filter
        val source = profiles ?: return emptyMap()
        // 有专属策略时也可能用到换手率/PE/PB（专属那条的筛选条件），一并读库；读库不联网，代价很小
        if (!scoped && (!filter.enabled || !filter.quoteCondition)) return emptyMap()
        val cached = runCatching { source.cached(codes) }.getOrNull().orEmpty()
        return cached.mapValues { (_, profile) ->
            QuoteFacts(turnoverRate = profile.turnoverRate, pe = profile.pe, pb = profile.pb)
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

    /** 一批运行的共享状态：规则 + 持仓成本 + 档案字段 + 逐条策略 + 失败汇总。 */
    private class AnalyzeContext(
        /** 本批的池与策略清单：只有带专属策略的股票才会被单独改写规则。 */
        val batch: PoolBatch,
        val rules: StrategyRules,
        val costs: Map<String, Double>,
        val facts: Map<String, QuoteFacts> = emptyMap(),
        /** 每条启用策略各一份参数，用于逐条提示；为空则只出合并结论。 */
        val specs: List<RuleSpec> = emptyList(),
        /** 失败汇总跨池共用：多池分批跑时，"这一轮坏了多少只"仍是一个总数。 */
        val tally: FailureTally = FailureTally(),
        /** 大盘当日快照：个股模式的「环境档」条件用；null 表示指数没取到。 */
        val index: IndexFacts? = null,
        private val compiled: ConcurrentHashMap<String, StrategyRules> = ConcurrentHashMap(),
    ) {
        /** 逐只规则：专属策略替换同类全局，编译一次缓存一次。 */
        fun rulesOf(symbol: String): StrategyRules =
            if (symbol !in batch.scopedSymbols) rules else compiled.computeIfAbsent(symbol) { batch.rulesFor(it) }

        fun specsOf(symbol: String): List<RuleSpec> =
            if (symbol !in batch.scopedSymbols) specs else batch.specsFor(symbol)

        fun fail(error: AppError): StrategyResult? = tally.fail(error)
    }

    /** 失败计数与分类：样例只留第一条，汇总只在两种以上原因时给出。 */
    private class FailureTally {
        private val failed = AtomicInteger(0)
        private val firstSample = AtomicReference<String?>(null)
        private val buckets = ConcurrentHashMap<String, AtomicInteger>()

        fun fail(error: AppError): StrategyResult? {
            failed.incrementAndGet()
            firstSample.compareAndSet(null, error.brief())
            buckets.computeIfAbsent(error.kind()) { AtomicInteger(0) }.incrementAndGet()
            return null
        }

        fun count(): Int = failed.get()

        fun sampleText(): String? = firstSample.get()

        fun breakdown(): String? {
            if (buckets.size <= 1) return null
            return buckets.entries.sortedByDescending { it.value.get() }
                .joinToString(" · ") { "${it.key} ${it.value.get()}" }
        }
    }

    companion object {
        /** 选股页「所有股票池」的虚拟池 ID：不落盘进管理配置，只作为运行与历史的键。 */
        const val ALL_POOLS_ID = "all-pools"
        const val ALL_POOLS_NAME = "所有股票池"
        const val PARALLEL = 6
        const val MIN_LIMIT = 10
        const val MAX_LIMIT = 200
        const val ATTEMPTS = 2
        const val RETRY_DELAY_MS = 500L
        /** 判 MA20 只需 21 根，取 40 根留缓冲。 */
        private const val REGIME_BARS = 40
        const val DETAIL_BARS_MAX = 400
        const val DETAIL_BARS_KEEP = 300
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

        /** 汇总用的粗分类，不把每只票的具体报文都摊开。 */
        private fun AppError.kind(): String = when (this) {
            is AppError.Network -> "网络"
            is AppError.DataUnavailable ->
                if (reason.contains("日线不足")) "日线不足" else "数据缺失"
            is AppError.InvalidConfig -> "代码非法"
            is AppError.StorageFailure -> "存储失败"
            is AppError.AlgorithmFailure -> "策略失败"
            AppError.Unauthorized -> "未授权"
            AppError.Cancelled -> "已取消"
        }
    }
}
