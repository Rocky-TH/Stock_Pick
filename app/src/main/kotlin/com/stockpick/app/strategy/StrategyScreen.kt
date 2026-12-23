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
import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.model.Quote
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

/** 池内股票最多列这么多行：再多就进「我的 → 股票池」看，避免一次渲染几千行。 */
internal const val MAX_POOL_ROWS = 300

/** 选股页的全部可变状态；不引 ViewModel，页面重建时随 remember 一起销毁。 */
@Suppress("TooManyFunctions") // 页面状态：选择项、开关、运行、池内清单、折叠状态都挂在这一个状态类上
class StrategyUiState(
    private val runner: StrategyRunner,
    private val history: RunHistoryStore,
    private val router: SourceRouter? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var pools by mutableStateOf<List<StockPool>>(emptyList())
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
    var lastForPool by mutableStateOf<RunRecord?>(null)
        private set
    var previewOpen by mutableStateOf(true)
        private set
    var lastRunOpen by mutableStateOf(false)
        private set

    suspend fun load() {
        previous = history.load()
        pools = runner.pools()
        if (selectedPoolId == null) selectedPoolId = pools.firstOrNull()?.id
        loadPoolContext()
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

    fun closeDetail() {
        detail = null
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
        val record = RunRecord(
            ranAt = clock(),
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
    }

    /**
     * 读池内成分 + 报价 + 该池上次运行记录。
     *
     * 报价按 50 一批取前 [MAX_POOL_ROWS] 只；池再大也只到上限，不让"选一下池"变成一次全池风暴。
     */
    private suspend fun loadPoolContext() {
        val pool = pools.firstOrNull { it.id == selectedPoolId }
        if (pool == null) {
            poolRows = emptyList()
            poolQuotes = emptyMap()
            poolTotal = 0
            lastForPool = null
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
        val picked = onlyPicked && report != null
        val rows = if (picked) poolRows.filter { resultsByCode[it.symbol]?.passed == true } else poolRows
        return when {
            report == null -> rows
            sort == ResultSort.SCORE -> rows.sortedWith(
                compareByDescending<UniverseEntry> { resultsByCode[it.symbol]?.score ?: -1.0 }.thenBy { it.symbol },
            )
            else -> rows.sortedWith(
                compareByDescending<UniverseEntry> { resultsByCode[it.symbol]?.changePct ?: Double.MIN_VALUE }
                    .thenBy { it.symbol },
            )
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

@Suppress("LongParameterList") // 运行器 + 历史 + 布局 + 详情取数 + 报价路由，都是页面直接用的门面
@Composable
fun StrategyScreen(
    runner: StrategyRunner,
    history: RunHistoryStore,
    modifier: Modifier = Modifier,
    details: MarketDetailRepository? = null,
    router: SourceRouter? = null,
) {
    val state = remember(runner, history, router) { StrategyUiState(runner, history, router) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { state.load() }

    Column(modifier = modifier.fillMaxSize().background(StockColors.Background)) {
        StrategyToolbar(state, onRun = { state.start(scope) }, onSelectPool = { state.selectPool(it, scope) })
        LazyColumn(modifier = Modifier.fillMaxSize().background(StockColors.Card)) {
            item { PoolHead(state) }
            if (state.report != null) item { StrategySummary(state, onToggleDetails = state::toggleDetails) }
            state.error?.let { message -> item { ErrorLine(message) } }
            if (state.previewOpen) {
                item { PoolFilterRow(state) }
                item { PoolTableHeader() }
                items(state.poolView, key = { it.symbol }) { entry ->
                    PoolRow(
                        data = PoolRowData(entry, state.poolQuotes[entry.symbol], state.resultsByCode[entry.symbol]),
                        onClick = { result -> state.openDetail(result) },
                    )
                }
                item { PoolFooter(state) }
            }
        }
    }

    state.detail?.let {
        StrategyDetailDialog(
            it,
            onDismiss = state::closeDetail,
            barsOf = state::barsOf,
            details = details,
        )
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
