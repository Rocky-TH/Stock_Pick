package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import com.stockpick.core.common.AppError
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.StrategyResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 结果排序：得分（策略默认）或涨幅（看当天谁最强）。 */
enum class ResultSort(val label: String) {
    SCORE("得分"),
    CHANGE("涨幅"),
}

/** 选股页的全部可变状态；不引 ViewModel，页面重建时随 remember 一起销毁。 */
@Suppress("TooManyFunctions") // 页面状态：选择项、开关、运行、对比、行可见性都挂在这一个状态类上
class StrategyUiState(
    private val runner: StrategyRunner,
    private val history: RunHistoryStore,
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

    suspend fun load() {
        previous = history.load()
        pools = runner.pools()
        if (selectedPoolId == null) selectedPoolId = pools.firstOrNull()?.id
    }

    fun selectPool(id: String) {
        if (!running) selectedPoolId = id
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
                    diff = RunHistoryStore.diff(previous, outcome.data.results.filter { it.passed }.map { it.code })
                    saveRecord(outcome.data)
                }
                is Outcome.Failure -> error = outcome.error.readable()
            }
            running = false
        }
    }

    private suspend fun saveRecord(report: RunReport) {
        val record = RunRecord(
            ranAt = clock(),
            poolName = report.poolName,
            analyzed = report.analyzed,
            picked = report.picked,
            elapsedMs = report.elapsedMs,
            rulesText = report.rulesText,
            codes = report.results.filter { it.passed }.map { it.code }.take(MAX_HISTORY_CODES),
        )
        history.save(record)
        previous = record
    }

    /** 进度条用确定比例，避免"文字 36% 但条子只有一小段"的错觉。 */
    val ratio: Float
        get() {
            val total = total.takeIf { it > 0 } ?: limit
            return if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
        }

    /** 只看入选 + 排序 + 最多展示 [MAX_ROWS] 行（全池跑时结果可能上千行）。 */
    val visibleResults: List<StrategyResult>
        get() {
            val all = report?.results.orEmpty().let { if (onlyPicked) it.filter { r -> r.passed } else it }
            val sorted = when (sort) {
                ResultSort.SCORE -> all.sortedWith(
                    compareByDescending<StrategyResult> { it.score }.thenBy { it.code },
                )
                ResultSort.CHANGE -> all.sortedWith(
                    compareByDescending<StrategyResult> { it.changePct }.thenBy { it.code },
                )
            }
            return sorted.take(MAX_ROWS)
        }

    /** 被截掉的行数，页面上用一行灰字说明，不让人误以为只有这么多。 */
    val hiddenCount: Int
        get() {
            val totalRows = report?.results.orEmpty().count { !onlyPicked || it.passed }
            return (totalRows - MAX_ROWS).coerceAtLeast(0)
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
internal const val MAX_ROWS = 300
private const val MAX_HISTORY_CODES = 800

@Suppress("LongParameterList") // 运行器 + 历史 + 布局 + 详情取数，都是页面直接用的门面
@Composable
fun StrategyScreen(
    runner: StrategyRunner,
    history: RunHistoryStore,
    modifier: Modifier = Modifier,
    details: MarketDetailRepository? = null,
) {
    val state = remember(runner, history) { StrategyUiState(runner, history) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { state.load() }

    Column(modifier = modifier.fillMaxSize().background(StockColors.Background)) {
        StrategyToolbar(state, onRun = { state.start(scope) })
        StrategySummary(state)
        StrategyHeaderRow(state)
        if (state.running) {
            Text(
                text = progressText(state),
                color = StockColors.SubText,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        state.error?.let {
            Text(
                text = it,
                color = StockColors.Accent,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        StrategyResultList(state)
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

private fun progressText(state: StrategyUiState): String {
    val total = state.total.takeIf { it > 0 } ?: state.limit
    val percent = if (total > 0) state.done * PERCENT / total else 0
    return "正在分析 ${state.done}/$total 只（$percent%）…"
}

private const val PERCENT = 100
