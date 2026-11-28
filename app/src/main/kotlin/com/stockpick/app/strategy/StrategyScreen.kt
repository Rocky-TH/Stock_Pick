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
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.strategy.model.StrategyResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 选股页的全部可变状态；不引 ViewModel，页面重建时随 remember 一起销毁。 */
class StrategyUiState(private val runner: StrategyRunner) {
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
    var detail by mutableStateOf<StrategyResult?>(null)
        private set

    suspend fun load() {
        pools = runner.pools()
        if (selectedPoolId == null) selectedPoolId = pools.firstOrNull()?.id
    }

    fun selectPool(id: String) {
        if (!running) selectedPoolId = id
    }

    fun selectLimit(value: Int) {
        if (!running) limit = value
    }

    fun toggleOnlyPicked() {
        onlyPicked = !onlyPicked
    }

    fun openDetail(result: StrategyResult) {
        detail = result
    }

    fun closeDetail() {
        detail = null
    }

    fun start(scope: CoroutineScope) {
        val poolId = selectedPoolId ?: return
        if (running) return
        running = true
        error = null
        report = null
        done = 0
        total = 0
        scope.launch {
            val outcome = runner.run(poolId, limit) { progress, count ->
                done = progress
                total = count
            }
            when (outcome) {
                is Outcome.Success -> report = outcome.data
                is Outcome.Failure -> error = outcome.error.readable()
            }
            running = false
        }
    }

    val visibleResults: List<StrategyResult>
        get() {
            val all = report?.results.orEmpty()
            return if (onlyPicked) all.filter { it.passed } else all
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

private const val DEFAULT_LIMIT = 100

@Composable
fun StrategyScreen(runner: StrategyRunner, modifier: Modifier = Modifier) {
    val state = remember { StrategyUiState(runner) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { state.load() }

    Column(modifier = modifier.fillMaxSize().background(StockColors.Background)) {
        StrategyToolbar(state, onRun = { state.start(scope) })
        StrategySummary(state)
        StrategyHeaderRow()
        if (state.running) {
            Text(
                text = "正在分析 ${state.done}/${state.total.takeIf { it > 0 } ?: state.limit} 只…",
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

    state.detail?.let { StrategyDetailDialog(it, onDismiss = state::closeDetail) }
}
