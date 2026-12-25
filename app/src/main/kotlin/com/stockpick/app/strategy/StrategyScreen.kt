package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.app.tail.TailConfig
import com.stockpick.app.tail.TailPanel
import com.stockpick.app.tail.TailScreenModel
import com.stockpick.app.tail.TailSettingsDialog
import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.model.Quote
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.market.paging.QuotePagingPolicy
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.StrategyResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 结果排序：得分（策略默认）或涨幅（看当天谁最强）。 */
enum class ResultSort(val label: String) {
    SCORE("得分"),
    CHANGE("涨幅"),
}

/**
 * 选股页的两种策略口径。
 *
 * 综合选股 = 出厂五类（选股/筛选/打分/买入/卖出）合并跑；
 * 尾盘战法 = 14:30 后按涨幅/换手/量比/分时强弱选股、14:35 起分批买、次日 9:30~10:00 处置。
 * 两者是并列关系，所以做成同一页的切换项，而不是两个底部 tab。
 */
enum class StrategyMode(val label: String) {
    COMBINED("综合选股"),
    TAIL("尾盘战法"),
}

/** 池内股票最多列这么多行：再多就进「我的 → 股票池」看，避免一次渲染几千行。 */
internal const val MAX_POOL_ROWS = 300

/**
 * 选股页的全部可变状态。
 *
 * 实例由 `MainActivity` 的 `remember` 持有：切到行情页/尾盘页再切回来，本次运行的逐票结论还在，
 * 不用重跑；页面自己的组合树被拆掉不影响这份状态。
 */
@Suppress("TooManyFunctions", "LongParameterList") // 页面状态：选择项、开关、运行、池内清单、折叠状态都挂在这一个状态类上；依赖是取数门面
internal class StrategyUiState(
    private val runner: StrategyRunner,
    private val history: RunHistoryStore,
    private val router: SourceRouter? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val symbols: SymbolResultStore? = null,
    /** 尾盘战法的状态与动作：并入本页后由这里统一调度，不再单独成页。 */
    val tail: TailScreenModel? = null,
) {
    var pools by mutableStateOf<List<StockPool>>(emptyList())
        private set

    /** 当前在跑哪套打法：综合选股 / 尾盘战法。切换不打断正在进行的运行。 */
    var mode by mutableStateOf(StrategyMode.COMBINED)
        private set
    var selectedPoolId by mutableStateOf<String?>(null)
        private set
    var limit by mutableStateOf(DEFAULT_LIMIT)
        private set
    var running by mutableStateOf(false)
        private set
    var done by mutableStateOf(0)
        private set
    var total by mutableStateOf(0)
        private set
    var report by mutableStateOf<RunReport?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var onlyPicked by mutableStateOf(false)
        private set
    var sort by mutableStateOf(ResultSort.SCORE)
        private set
    var detail by mutableStateOf<StrategyResult?>(null)
        private set
    var previous by mutableStateOf<RunRecord?>(null)
        private set
    var diff by mutableStateOf<RunDiff?>(null)
        private set
    var offline by mutableStateOf(false)
        private set

    /** 备注：运行结果的详细信息默认收起，点「详情」才展开。 */
    var showDetails by mutableStateOf(false)
        private set

    /** 池内股票清单（按池顺序，最多 [MAX_POOL_ROWS] 只）+ 各自的现价 + 上次运行的逐票结果。 */
    var poolRows by mutableStateOf<List<UniverseEntry>>(emptyList())
        private set
    var poolQuotes by mutableStateOf<Map<String, Quote>>(emptyMap())
        private set
    var poolTotal by mutableStateOf(0)
        private set
    var poolNote by mutableStateOf<String?>(null)
        private set
    var resultsByCode by mutableStateOf<Map<String, StrategyResult>>(emptyMap())
        private set

    /** 逐票上次运行快照（磁盘持久化）：换池、重启后页面照样能显示上次得分与信号。 */
    var symbolSnaps by mutableStateOf<Map<String, SymbolSnapshot>>(emptyMap())
        private set

    /** 只有快照、没有本次完整结果时的轻量明细弹窗。 */
    var snapshotDetail by mutableStateOf<SymbolSnapshot?>(null)
        private set
    var lastForPool by mutableStateOf<RunRecord?>(null)
        private set
    var previewOpen by mutableStateOf(true)
        private set
    var lastRunOpen by mutableStateOf(false)
        private set

    suspend fun load() {
        previous = history.load()
        // 逐票快照先读出来：页面一进来每只票就有"上次什么时候跑的、得了多少分"
        symbolSnaps = runCatching { symbols?.load() }.getOrNull().orEmpty()
        pools = runner.pools()
        if (selectedPoolId == null) selectedPoolId = defaultSelection()
        loadPoolContext()
        // 尾盘配置与上次扫描一起读：切到尾盘战法就能立刻看到上次的可买清单
        tail?.load()
    }

    /** 切换打法：综合选股 ↔ 尾盘战法。不清池选择，两套打法都看同一个池。 */
    fun selectMode(next: StrategyMode) {
        if (next == mode) return
        mode = next
        error = null
        showDetails = false
    }

    /** 尾盘扫描范围：跟随顶部 chip（「所有股票池」映射到尾盘口径的 all-pools）。 */
    val tailScopeId: String
        get() = if (isAllPools) TailConfig.ALL_POOLS else selectedPoolId.orEmpty()

    /** 尾盘运行：范围取顶部 chip，缓存口径沿用「仅缓存」开关。 */
    fun startTail() {
        val model = tail ?: return
        val poolId = tailScopeId
        if (poolId.isBlank()) return
        model.scanIn(poolId, offline)
    }

    /** 默认落在「所有股票池」：用户建池就是为了整体跑一遍；一个自建池都没有才退回第一个池。 */
    private fun defaultSelection(): String? =
        if (customPools.isEmpty()) pools.firstOrNull()?.id else StrategyRunner.ALL_POOLS_ID

    /**
     * 池列表跟着管理页走：新建/改名/删池之后 chip 与预览必须立刻一致。
     *
     * 早前 `pools` 只在 [load] 里读一次，删掉池再回到选股页还能看到那个池的 chip，
     * 点它跑出来的是一份空清单——用户会以为"策略跑不出结果"。
     */
    fun syncPools(latest: List<StockPool>, scope: CoroutineScope) {
        if (latest == pools) return
        pools = latest
        if (selectedPoolId != null && selectedPoolId != StrategyRunner.ALL_POOLS_ID &&
            pools.none { it.id == selectedPoolId }
        ) {
            selectedPoolId = defaultSelection()
        }
        scope.launch { loadPoolContext() }
    }

    /** 参与「所有股票池」的自建池（内置范围池不算，否则会退化成全市场）。 */
    val customPools: List<StockPool> get() = pools.filter { it.kind == PoolKind.CUSTOM }

    val isAllPools: Boolean get() = selectedPoolId == StrategyRunner.ALL_POOLS_ID

    /** 当前范围的名字：所有股票池 / 某个池 / 空。 */
    val scopeName: String
        get() = if (isAllPools) {
            StrategyRunner.ALL_POOLS_NAME
        } else {
            pools.firstOrNull { it.id == selectedPoolId }?.name.orEmpty()
        }

    fun selectPool(id: String, scope: CoroutineScope) {
        if (running || id == selectedPoolId) return
        selectedPoolId = id
        // 换池就清掉上一个池的结果，避免"看着 A 池的结果以为在跑 B 池"
        report = null
        diff = null
        error = null
        showDetails = false
        resultsByCode = emptyMap()
        scope.launch { loadPoolContext() }
    }

    fun selectLimit(value: Int) {
        if (!running) limit = value
    }

    fun selectSort(value: ResultSort) {
        sort = value
    }

    fun toggleOnlyPicked() {
        onlyPicked = !onlyPicked
    }

    /** 「仅用缓存」：不发行情请求，只跑本地已缓存的日线，适合通道被限流时复盘。 */
    fun toggleOffline() {
        if (!running) offline = !offline
    }

    fun toggleDetails() {
        showDetails = !showDetails
    }

    fun togglePreview() {
        previewOpen = !previewOpen
    }

    fun toggleLastRun() {
        lastRunOpen = !lastRunOpen
    }

    fun openDetail(result: StrategyResult) {
        detail = result
    }

    /** 只有上次快照时点任意一行：打开轻量明细（运行时间、得分、信号、命中提示）。 */
    fun openSnapshot(snap: SymbolSnapshot) {
        snapshotDetail = snap
    }

    fun closeDetail() {
        detail = null
        snapshotDetail = null
    }

    suspend fun barsOf(code: String): List<DailyBar> = runner.barsOf(code)

    fun start(scope: CoroutineScope) {
        val poolId = selectedPoolId ?: return
        if (running) return
        running = true
        error = null
        report = null
        diff = null
        resultsByCode = emptyMap()
        showDetails = false
        done = 0
        total = 0
        scope.launch {
            val outcome = runner.run(poolId, limit, offline) { progress, count ->
                done = progress
                total = count
            }
            when (outcome) {
                is Outcome.Success -> {
                    report = outcome.data
                    resultsByCode = outcome.data.results.associateBy { it.code }
                    diff = RunHistoryStore.diff(previous, outcome.data.results.filter { it.passed }.map { it.code })
                    saveRecord(outcome.data, poolId)
                }
                is Outcome.Failure -> error = outcome.error.readable()
            }
            running = false
        }
    }

    private suspend fun saveRecord(report: RunReport, poolId: String) {
        val ranAt = clock()
        val record = RunRecord(
            ranAt = ranAt,
            poolName = report.poolName,
            analyzed = report.analyzed,
            picked = report.picked,
            elapsedMs = report.elapsedMs,
            rulesText = report.rulesText,
            codes = report.results.filter { it.passed }.map { it.code }.take(MAX_HISTORY_CODES),
            poolId = poolId,
        )
        history.save(record)
        previous = record
        lastForPool = record
        // 逐票结果同步落盘：换池、重启、切到行情页都还能看到"上次跑的结论与时间"
        val store = symbols ?: return
        val batch = SymbolRunBatch(report.results, ranAt, poolId, report.poolName)
        symbolSnaps = runCatching { store.merge(symbolSnaps, batch) }.getOrDefault(symbolSnaps)
    }

    /**
     * 读池内成分 + 报价 + 该池上次运行记录。
     *
     * 报价按 50 一批取前 [MAX_POOL_ROWS] 只；池再大也只到上限，不让"选一下池"变成一次全池风暴。
     * 选中「所有股票池」时先把各自建池的代码合并去重，再走同一条取数路径。
     */
    private suspend fun loadPoolContext() {
        val pool = if (isAllPools) runner.mergedPool(pools) else pools.firstOrNull { it.id == selectedPoolId }
        if (pool == null) {
            poolRows = emptyList()
            poolQuotes = emptyMap()
            poolTotal = 0
            lastForPool = null
            poolNote = if (isAllPools && customPools.isEmpty()) "还没有自建股票池：到「我的 → 股票池」新建并添加股票" else null
            return
        }
        poolNote = null
        lastForPool = history.loadFor(pool.id)
        lastRunOpen = false
        val entries = runCatching { runner.resolveEntries(pool) }.getOrDefault(emptyList())
        poolTotal = entries.size
        poolRows = entries.take(MAX_POOL_ROWS)
        poolQuotes = quotesOf(poolRows.map { it.symbol })
    }

    /** 池内报价：按 50 一批取，取不到就只显示代码与名称，不让预览拖垮页面。 */
    private suspend fun quotesOf(codes: List<String>): Map<String, Quote> {
        val source = router ?: return emptyMap()
        if (codes.isEmpty()) return emptyMap()
        val quotes = mutableListOf<Quote>()
        QuotePagingPolicy.chunks(codes).forEach { part ->
            val outcome = runCatching { source.quotes(part) }.getOrNull()
            if (outcome is Outcome.Success) quotes += outcome.data.quotes
        }
        return quotes.associateBy { it.code }
    }

    /** 只看入选 + 排序，得到真正要画的行。 */
    val poolView: List<UniverseEntry>
        get() = filteredPool().take(MAX_POOL_ROWS)

    /** 被截掉的行数：页面上用一行灰字说明，不让人误以为池里只有这么多。 */
    val poolHidden: Int
        get() = (filteredPool().size - MAX_POOL_ROWS).coerceAtLeast(0)

    private fun filteredPool(): List<UniverseEntry> {
        // 只按"有没有结论"分支：本次跑过用内存结果，只有上次快照就用快照，两处口径一致
        val picked = onlyPicked && hasAnyResult
        val rows = if (picked) poolRows.filter { passedOf(it.symbol) } else poolRows
        if (!hasAnyResult) return rows
        return when (sort) {
            ResultSort.SCORE -> rows.sortedWith(
                compareByDescending<UniverseEntry> { scoreOf(it.symbol) }.thenBy { it.symbol },
            )
            ResultSort.CHANGE -> rows.sortedWith(
                compareByDescending<UniverseEntry> { changeOfRow(it.symbol) }.thenBy { it.symbol },
            )
        }
    }

    /** 本次结果优先，其次上次快照；都没有就返回 -1（排序时沉底）。 */
    private fun scoreOf(code: String): Double =
        resultsByCode[code]?.score ?: symbolSnaps[code]?.score ?: -1.0

    private fun passedOf(code: String): Boolean =
        resultsByCode[code]?.passed ?: (symbolSnaps[code]?.passed == true)

    private fun changeOfRow(code: String): Double =
        resultsByCode[code]?.changePct ?: symbolSnaps[code]?.changePct ?: Double.MIN_VALUE

    /** 池内有多少只带上次快照：页脚据此区分"从来没跑过"和"上次跑过、这次还没跑"。 */
    val snapCount: Int
        get() = poolRows.count { symbolSnaps.containsKey(it.symbol) }

    /** 池内有没有可用的结论（本次或上次）：决定要不要排序、要不要开「只看入选」。 */
    private val hasAnyResult: Boolean
        get() = report != null || poolRows.any { symbolSnaps.containsKey(it.symbol) }

    /** 尾盘运行中：工具条的进度条与按钮文案按它切换。 */
    val tailRunning: Boolean get() = tail?.running == true

    /** 尾盘扫描进度：0~1，用于确定式进度条。 */
    val tailRatio: Float
        get() {
            val progress = tail?.progress ?: return 0f
            return if (progress.second > 0) {
                (progress.first.toFloat() / progress.second).coerceIn(0f, 1f)
            } else {
                0f
            }
        }

    /** 进度条用确定比例，避免"文字 36% 但条子只有一小段"的错觉。 */
    val ratio: Float
        get() {
            val total = total.takeIf { it > 0 } ?: limit
            return if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
        }
}

/** 面向用户的中文错误文案，不把异常类名摊到界面上。 */
private fun AppError.readable(): String = when (this) {
    is AppError.Network -> "网络不可用，请检查连接后重试"
    is AppError.DataUnavailable -> "行情数据不可用：${reason.orEmpty()}"
    is AppError.InvalidConfig -> reason
    is AppError.AlgorithmFailure -> "策略计算失败"
    is AppError.StorageFailure -> "本地存储写入失败"
    AppError.Unauthorized -> "未授权，请先配置凭证"
    AppError.Cancelled -> "已取消"
}

internal const val DEFAULT_LIMIT = 100
internal const val FULL_POOL = 0
private const val MAX_HISTORY_CODES = 800

@Suppress("LongParameterList") // 状态（由外置保留，切页不丢）+ 布局 + 详情取数 + 最新池列表，都是页面直接用的门面
@Composable
internal fun StrategyScreen(
    state: StrategyUiState,
    modifier: Modifier = Modifier,
    details: MarketDetailRepository? = null,
    pools: List<StockPool> = emptyList(),
) {
    val scope = rememberCoroutineScope()
    // 管理页增删改池后，这里的 chip 与预览要跟着变，不能停在进来时那份池列表上
    LaunchedEffect(pools) { state.syncPools(pools, scope) }
    var tailSettings by remember { mutableStateOf(false) }
    val tailModel = state.tail

    Column(modifier = modifier.fillMaxSize().background(StockColors.Background)) {
        StrategyToolbar(
            state = state,
            onRun = { if (state.mode == StrategyMode.TAIL) state.startTail() else state.start(scope) },
            onSelectPool = { state.selectPool(it, scope) },
            onTailSettings = { tailSettings = true },
        )
        if (state.mode == StrategyMode.TAIL) {
            if (tailModel == null) {
                Text(
                    text = "尾盘战法不可用：缺少运行器依赖",
                    color = StockColors.SubText,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp),
                )
            } else {
                TailPanel(
                    model = tailModel,
                    onSettings = { tailSettings = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            CombinedResults(state)
        }
    }

    StrategyDialogs(state, details, tailModel, tailSettings) { tailSettings = false }
}

/** 三个弹窗（本次结果 / 上次快照 / 尾盘设置）单独成函数：主屏结构才会一眼看清。 */
@Suppress("LongParameterList") // 三个弹窗各自的开关都要读，拆成多个函数反而要重复判断同一份状态
@Composable
private fun StrategyDialogs(
    state: StrategyUiState,
    details: MarketDetailRepository?,
    tailModel: TailScreenModel?,
    tailSettings: Boolean,
    onCloseSettings: () -> Unit,
) {
    state.detail?.let {
        StrategyDetailDialog(it, onDismiss = state::closeDetail, barsOf = state::barsOf, details = details)
    }
    // 上次快照与本次结果打开的是同一个股票面板：上半部分是股票本身，下半部分是策略结论
    state.snapshotDetail?.let { snap ->
        SnapshotStockDialog(snap, onDismiss = state::closeDetail, barsOf = state::barsOf, details = details)
    }
    if (tailSettings && tailModel != null) TailSettingsDialog(tailModel, onDismiss = onCloseSettings)
}

/** 综合选股的列表：池头 → 运行概况 → 过滤行 → 逐票（含上次结论）。 */
@Composable
private fun CombinedResults(state: StrategyUiState) {
    LazyColumn(modifier = Modifier.fillMaxSize().background(StockColors.Card)) {
        item { PoolHead(state) }
        if (state.report != null) item { StrategySummary(state, onToggleDetails = state::toggleDetails) }
        state.error?.let { message -> item { ErrorLine(message) } }
        if (state.previewOpen) {
            item { PoolFilterRow(state) }
            item { PoolTableHeader() }
            items(state.poolView, key = { it.symbol }) { entry ->
                val result = state.resultsByCode[entry.symbol]
                val snap = state.symbolSnaps[entry.symbol]
                PoolRow(
                    data = PoolRowData(entry, state.poolQuotes[entry.symbol], result, snap),
                    onClick = {
                        if (result != null) state.openDetail(result) else snap?.let(state::openSnapshot)
                    },
                )
            }
            item { PoolFooter(state) }
        }
    }
}

@Composable
private fun ErrorLine(message: String) {
    Text(
        text = message,
        color = StockColors.Accent,
        fontSize = 12.sp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
