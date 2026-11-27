package com.stockpick.app.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.model.ScoreBreakdown
import com.stockpick.domain.market.model.SourceHealth
import com.stockpick.domain.market.repository.QuoteBatch
import com.stockpick.domain.market.repository.SourceChangeEvent
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.selection.ElectionResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 调试自检页（仅 debug 构建展示）：把 M2 行情块的运行结果摊在屏幕上，
 * 便于在模拟器/真机上肉眼验证选源、打分、报价与切换事件，不占正式 UI。
 */
@Composable
fun MarketStatusScreen(router: SourceRouter, modifier: Modifier = Modifier) {
    val state = remember { MarketDebugState(router) }

    LaunchedEffect(Unit) {
        router.sourceEvents.collect { state.pushEvent(it) }
    }
    LaunchedEffect(Unit) { state.refresh() }

    MarketStatusContent(state, modifier)
}

@Composable
private fun MarketStatusContent(state: MarketDebugState, modifier: Modifier = Modifier) {
    LaunchedEffect(state.autoRefresh) {
        if (!state.autoRefresh) return@LaunchedEffect
        while (true) {
            delay(AUTO_REFRESH_MS)
            state.refresh()
        }
    }

    Scaffold(modifier = modifier) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("行情源自检（debug）", style = MaterialTheme.typography.titleLarge)
            RefreshBar(state)
            MarketCards(state)
        }
    }
}

@Composable
private fun RefreshBar(state: MarketDebugState) {
    val scope = rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { scope.launch { state.refresh() } }, enabled = !state.busy) {
            Text(if (state.busy) "请求中…" else "刷新")
        }
        Column {
            Text("上次刷新：${state.lastRefresh}", fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = state.autoRefresh,
                    onCheckedChange = { state.autoRefresh = it },
                    modifier = Modifier.scale(SWITCH_SCALE),
                )
                Text("每 ${AUTO_REFRESH_MS / MILLIS_PER_SECOND}s 自动刷新", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun MarketCards(state: MarketDebugState) {
    state.error?.let { Text("错误：$it", fontSize = 12.sp) }
    state.election?.let { ElectionCard(it, state.health) }
    state.batch?.let { BatchCard(it) }
    EventCard(state.events)
    Text(
        "分数 = 成功率 40% + 延迟 37% + 新鲜度 13% + 稳定性 10%；" +
            "延迟 ≥1200ms 记 0 分，≤150ms 记满分。",
        fontSize = 11.sp,
    )
}

/** 自检页的取数与状态：bootstrap → 报价 → 立即重算 → 读健康快照。 */
private class MarketDebugState(private val router: SourceRouter) {
    var election by mutableStateOf<ElectionResult?>(null)
    var batch by mutableStateOf<QuoteBatch?>(null)
    var health by mutableStateOf<Map<String, SourceHealth>>(emptyMap())
    var error by mutableStateOf<String?>(null)
    var events by mutableStateOf<List<SourceChangeEvent>>(emptyList())
    var busy by mutableStateOf(false)
    var autoRefresh by mutableStateOf(true)
    var lastRefresh by mutableStateOf("—")

    fun pushEvent(event: SourceChangeEvent) {
        events = (events + event).takeLast(EVENT_KEEP)
    }

    suspend fun refresh() {
        if (busy) return
        busy = true
        error = null
        // 只有首轮需要 bootstrap；后续刷新只取报价并重算，避免刷屏切换事件
        if (election == null) {
            when (val boot = router.bootstrap()) {
                is Outcome.Success -> election = boot.data
                is Outcome.Failure -> error = boot.error.toString()
            }
        }
        when (val quotes = router.quotes(DEMO_CODES)) {
            is Outcome.Success -> {
                batch = quotes.data
                // 拿到真实延迟样本后立即重算，便于观察分数随样本变化
                (router.rescoreNow() as? Outcome.Success)?.let { election = it.data }
            }
            is Outcome.Failure -> if (error == null) error = quotes.error.toString()
        }
        health = router.healthSnapshot().associateBy { it.sourceId }
        lastRefresh = TIME_FORMAT.format(LocalTime.now(SHANGHAI))
        busy = false
    }
}

@Composable
private fun ElectionCard(election: ElectionResult, health: Map<String, SourceHealth>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("当前选源：${election.primary?.sourceId ?: "无可用源"}", fontSize = 15.sp)
            if (election.degradedStart) Text("⚠ 最高分低于 40，标记 degradedStart", fontSize = 12.sp)
            election.chain.forEachIndexed { index, score ->
                Column {
                    Text(
                        "${if (index == 0) "首选" else "备选$index"} ${score.sourceId}  " +
                            "总分=${score.total.oneDecimal()}  ${score.state}",
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(health[score.sourceId].describe(), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(score.breakdown.describe(), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
            election.excluded.forEach { excluded ->
                Text("剔除 ${excluded.sourceId}：${excluded.reason}", fontSize = 11.sp)
            }
        }
    }
}

private fun SourceHealth?.describe(): String {
    val samples = this?.totalRequests ?: 0
    val successRate = (this?.ewmaSuccessRate ?: DEFAULT_SUCCESS_RATE).percent()
    val p95 = this?.p95LatencyMs() ?: "—"
    val failures = this?.consecutiveFailures ?: 0
    return "样本=$samples  成功率=$successRate  p95=${p95}ms  连续失败=$failures"
}

/** 把 0~1 的四个分项摊开，便于核对权重是否按预期起作用。 */
private fun ScoreBreakdown.describe(): String =
    "分项 成功=${successDim.whole()} 延迟=${latencyDim.whole()} " +
        "新鲜=${freshnessDim.whole()} 稳定=${stabilityDim.whole()}"

private fun Double.whole(): String = java.lang.String.format(java.util.Locale.US, "%.0f", this * PERCENT)

@Composable
private fun BatchCard(batch: QuoteBatch) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "报价批次：${batch.sourceId}  传输=${batch.latencyMs}ms  尝试=${batch.attempts} 次",
                fontSize = 14.sp,
            )
            batch.quotes.forEach { quote -> QuoteBlock(quote) }
            if (batch.quotes.isEmpty()) Text("本批次为空", fontSize = 12.sp)
        }
    }
}

@Composable
private fun QuoteBlock(quote: Quote) {
    val change = quote.last - quote.prevClose
    val percent = if (quote.prevClose > 0) change / quote.prevClose * PERCENT else 0.0
    Column {
        Text(
            "${quote.code}  ${quote.last.oneDecimal()}  " +
                (if (change >= 0) "+" else "") + percent.oneDecimal() + "%",
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            "量=${quote.volume / WAN_LOT}万手  额=${(quote.turnover / ONE_YI).oneDecimal()}亿  " +
                TIME_FORMAT.format(LocalDateTime.ofInstant(quote.timestamp, SHANGHAI)),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun EventCard(events: List<SourceChangeEvent>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("切换事件（最近 ${events.size} 条）", fontSize = 14.sp)
            if (events.isEmpty()) Text("暂未收到事件", fontSize = 12.sp)
            events.asReversed().forEach { event ->
                Text(
                    TIME_FORMAT.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(event.atEpochMs), SHANGHAI)) +
                        "  ${event.reason}  ${event.previousSourceId ?: "-"} → ${event.sourceId}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

private fun Double.oneDecimal(): String = java.lang.String.format(java.util.Locale.US, "%.1f", this)

private fun Double.percent(): String = java.lang.String.format(java.util.Locale.US, "%.0f%%", this * PERCENT)

private val SHANGHAI: ZoneId = ZoneId.of("Asia/Shanghai")
private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val DEMO_CODES = listOf("600519.SH", "000001.SZ", "300750.SZ")
private const val EVENT_KEEP = 10
private const val AUTO_REFRESH_MS = 15_000L
private const val MILLIS_PER_SECOND = 1_000L
private const val SWITCH_SCALE = 0.8f
private const val WAN_LOT = 10_000L
private const val ONE_YI = 100_000_000.0
private const val PERCENT = 100.0
private const val DEFAULT_SUCCESS_RATE = 0.5


