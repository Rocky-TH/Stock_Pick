package com.stockpick.app.backtest

import com.stockpick.app.strategy.StrategyRulesBuilder
import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.strategy.engine.BacktestConfig
import com.stockpick.domain.strategy.engine.BacktestEngine
import com.stockpick.domain.strategy.engine.BacktestStats
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.spi.KlineSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate

/** 回测请求：窗口长度、是否只用本地缓存、成本与止损口径。 */
data class BacktestRequest(
    /** 窗口交易日数：只看最近这么多天的信号，更早的日线只用于算均线与前高。 */
    val days: Int = DEFAULT_DAYS,
    /** true 时不发网络请求，只用库里已有的日线；样本不够就缩短窗口。 */
    val offline: Boolean = false,
    /** 止损按收盘判定（true）还是盘中触及即走（false）。 */
    val stopOnClose: Boolean = true,
    /** 双边成本（佣金 + 印花税 + 滑点）。 */
    val costRate: Double = DEFAULT_COST,
    /** 单次最多回测多少只：池可能有上千只，回测按池内顺序截断。 */
    val maxSymbols: Int = MAX_SYMBOLS,
) {
    companion object {
        const val DEFAULT_DAYS = 60
        const val DEFAULT_COST = 0.0025
        const val MAX_SYMBOLS = 200
    }
}

/**
 * 一次池级回测的结论。
 *
 * 只存"能不能下判断"的字段：样本、笔数、胜率、≥5% 占比、平均收益、平均持有、出场分布。
 * 逐笔明细不落盘（几百笔会让文件涨到几 MB），要看单笔去 `tests/backtest` 的离线报告。
 */
data class PoolBacktestReport(
    val poolId: String,
    val poolName: String,
    val ranAt: Long,
    /** 该池这次用的策略：「跟随全局」或「绑定 2 条：…」。 */
    val bindingText: String,
    /** 规则摘要，与选股页运行摘要同一套文案。 */
    val rulesText: String,
    val from: String,
    val to: String,
    /** 实际参与的交易日数（样本不足时会小于请求的窗口）。 */
    val days: Int,
    val analyzed: Int,
    val skipped: Int,
    val trades: Int,
    val winRate: Double,
    val hitFiveRate: Double,
    val averageReturn: Double,
    val averageDays: Double,
    val byReason: Map<String, Int>,
    val offline: Boolean,
    /** 样本不足、窗口缩短等需要说明的情况。 */
    val note: String? = null,
) {
    val windowText: String get() = "$from ~ $to（$days 个交易日）"

    /** 一行结论：胜率与 ≥5% 占比是用户最终关心的两个数。 */
    val headline: String
        get() = if (trades == 0) {
            "窗口内没有触发信号的交易"
        } else {
            "胜率 ${pct(winRate)} · ≥5% ${pct(hitFiveRate)} · 平均 ${signed(averageReturn)}"
        }

    private fun pct(value: Double): String = String.format(java.util.Locale.CHINA, "%.0f%%", value * PERCENT)

    private fun signed(value: Double): String =
        String.format(java.util.Locale.CHINA, "%+.2f%%", value * PERCENT)

    private companion object {
        const val PERCENT = 100.0
    }
}

/**
 * 池级历史回测：池成分 → 真实日线（本地库优先、样本不足补抓）→ [BacktestEngine]。
 *
 * 与 App 内选股共用同一套 [StrategyRulesBuilder] 规则与同一份日线缓存，
 * 所以"回测里能不能买"和"跑出来的信号"是同一个口径，不存在两套参数。
 */
class PoolBacktester(
    private val klines: KlineSource,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * 跑一次回测。策略先按该池绑定过滤（未绑定则跟随全局），因此同一个池换了绑定，
     * 回测结论会跟着变——这也是"绑定能不能打"的唯一验证方式。
     */
    @Suppress("LongParameterList", "LongMethod") // 池、策略、请求、进度回调四样必需；流程是"校验→取数→选窗→回测→落结论"一条线
    suspend fun run(
        pool: StockPool,
        strategies: List<StrategyItem>,
        request: BacktestRequest = BacktestRequest(),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Outcome<PoolBacktestReport> {
        val rules = StrategyRulesBuilder.from(StrategyRulesBuilder.effective(strategies, pool))
        if (!rules.pick.enabled) {
            return Outcome.Failure(
                AppError.InvalidConfig("strategy", "这个池没有启用的选股策略：绑定一条选股策略，或恢复跟随全局"),
            )
        }
        val codes = pool.symbols.distinct().take(request.maxSymbols.coerceIn(1, BacktestRequest.MAX_SYMBOLS))
        if (codes.isEmpty()) {
            return Outcome.Failure(AppError.InvalidConfig("pool", "这个池还没有股票：先在池内「搜索添加」"))
        }
        val series = loadAll(codes, request, onProgress)
        val usable = series.filter { it.bars.size >= MIN_BARS }
        if (usable.isEmpty()) {
            return Outcome.Failure(
                AppError.DataUnavailable(pool.name, "没有可用的历史日线：先跑一次选股（会顺带补日线），或关掉「仅缓存」"),
            )
        }
        val window = windowOf(usable, request.days)
        val stats = BacktestEngine.run(
            series = usable,
            rules = rules,
            config = BacktestConfig(
                start = window.first,
                end = window.second,
                costRate = request.costRate,
                stopOnClose = request.stopOnClose,
            ),
        )
        klines.flush()
        return Outcome.Success(
            PoolBacktestReport(
                poolId = pool.id,
                poolName = pool.name,
                ranAt = clock(),
                bindingText = StrategyRulesBuilder.bindingText(strategies, pool),
                rulesText = StrategyRulesBuilder.describe(rules),
                from = window.first.toString(),
                to = window.second.toString(),
                days = window.third,
                analyzed = usable.size,
                skipped = codes.size - usable.size,
                trades = stats.trades.size,
                winRate = stats.winRate,
                hitFiveRate = stats.hitFiveRate,
                averageReturn = stats.averageReturn,
                averageDays = stats.averageDays,
                byReason = reasonCounts(stats),
                offline = request.offline,
                note = noteOf(codes.size, usable.size, window.third, request.days),
            ),
        )
    }

    /** 并发取日线；单只失败只计入样本缺口，不打断整池。 */
    private suspend fun loadAll(
        codes: List<String>,
        request: BacktestRequest,
        onProgress: (Int, Int) -> Unit,
    ): List<KlineSeries> = coroutineScope {
        val gate = Semaphore(PARALLEL)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        codes.map { code ->
            async(Dispatchers.IO) {
                gate.withPermit { loadSeries(code, request) }.also { onProgress(done.incrementAndGet(), codes.size) }
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * 取一只票的日线：先用缓存（命中即返回），样本不够再强制刷新一次。
     *
     * 常规运行只缓存 90 根，回测要 62 根打底 + 窗口，所以"够不够"按 [needOf] 判断；
     * 刷新后缓存文件会变成 260 根，对后续选股只有好处（更多上下文，不改变最近一根）。
     */
    private suspend fun loadSeries(code: String, request: BacktestRequest): KlineSeries? {
        if (request.offline) return klines.cachedOnly(code)
        val need = needOf(request.days)
        val cached = (runCatching { klines.daily(code, HISTORY_BARS) }.getOrNull() as? Outcome.Success)?.data
        if (cached != null && cached.bars.size >= need) return cached
        val refreshed = (runCatching { klines.daily(code, HISTORY_BARS, refresh = true) }.getOrNull()
            as? Outcome.Success)?.data
        return refreshed ?: cached
    }

    /** 需要多少根：62 根指标打底 + 窗口 + 信号日与次日各一根。 */
    private fun needOf(days: Int): Int = MIN_BARS + days + 2

    /**
     * 窗口 = 所有样本日期并集的最后 [days] 段。
     *
     * 用并集而不是某一只票的日期：停机复牌的票会把窗口算短，
     * 并集只取"市场真实有交易的日子"，回测窗口才和用户理解的"最近 60 个交易日"一致。
     */
    private fun windowOf(series: List<KlineSeries>, days: Int): Triple<LocalDate, LocalDate, Int> {
        val dates = series.flatMap { item -> item.bars.map { it.date } }.distinct().sorted()
        val size = (days + 1).coerceAtMost(dates.size).coerceAtLeast(1)
        return Triple(dates[dates.size - size], dates.last(), size - 1)
    }

    private fun reasonCounts(stats: BacktestStats): Map<String, Int> =
        stats.byReason.entries.sortedByDescending { it.value.size }
            .associate { it.key.label to it.value.size }

    @Suppress("LongParameterList") // 四个计数并列比较，包成一个对象只是多一层解构
    private fun noteOf(total: Int, usable: Int, days: Int, requested: Int): String? = when {
        usable < total -> "${total - usable} 只样本不足 $MIN_BARS 根日线，已跳过"
        days < requested -> "历史样本只够 $days 个交易日，窗口比请求的 $requested 天短"
        else -> null
    }

    private companion object {
        /** 与 [BacktestEngine] 的 MIN_BARS 对齐：低于这个数算不出 60 日新高与 20 日均量。 */
        const val MIN_BARS = 62
        const val HISTORY_BARS = 260
        const val PARALLEL = 4
    }
}
