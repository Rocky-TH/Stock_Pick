package com.stockpick.app.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.backtest.BacktestRequest
import com.stockpick.app.backtest.PoolBacktestReport
import com.stockpick.app.backtest.PoolBacktestStore
import com.stockpick.app.backtest.PoolBacktester
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyItem
import kotlinx.coroutines.launch
import java.util.Locale

private const val TITLE_FONT = 13
private const val BODY_FONT = 12
private const val NOTE_FONT = 11
private const val PERCENT = 100.0
private const val GAP = 4

/** 可选的窗口长度：太短（30 天）信号少但快，90 天更接近"这套绑定长期能不能打"。 */
private const val WINDOW_SHORT = 30
private const val WINDOW_MID = 60
private const val WINDOW_LONG = 90
private val WINDOW_CHOICES = listOf(WINDOW_SHORT, WINDOW_MID, WINDOW_LONG)

/**
 * 池内历史回测：用真实日线重放这个池绑定的策略，给出胜率、≥5% 占比与出场分布。
 *
 * 结论只看"这套绑定"——换绑定、换窗口、开不开仅缓存都会重跑一次，
 * 跑完落盘，下次进池直接显示上次结论，不必天天重算。
 */
@Suppress("LongParameterList", "LongMethod") // 五样输入都必需；弹窗本身是"口径 → 运行 → 结论"三段堆叠
@Composable
internal fun PoolBacktestDialog(
    pool: StockPool,
    strategies: List<StrategyItem>,
    backtester: PoolBacktester,
    store: PoolBacktestStore?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var days by remember(pool.id) { mutableStateOf(BacktestRequest.DEFAULT_DAYS) }
    var offline by remember(pool.id) { mutableStateOf(false) }
    var running by remember(pool.id) { mutableStateOf(false) }
    var progress by remember(pool.id) { mutableStateOf(0 to pool.symbols.size) }
    var report by remember(pool.id) { mutableStateOf<PoolBacktestReport?>(null) }
    var error by remember(pool.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(pool.id) {
        report = runCatching { store?.load()?.get(pool.id) }.getOrNull()
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("「${pool.name}」历史回测") },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    text = "用池内股票的真实日线重放绑定策略：次日开盘买入，按同一条卖出规则出场，已扣 0.25% 双边成本。",
                    color = StockColors.SubText,
                    fontSize = NOTE_FONT.sp,
                    lineHeight = 15.sp,
                )
                WindowRow(days, enabled = !running) { days = it }
                Text(
                    text = if (offline) "仅缓存：不发网络，样本不够就跳过" else "会用网络补齐不足的日线（一只最多 260 根）",
                    color = StockColors.SubText,
                    fontSize = NOTE_FONT.sp,
                    modifier = Modifier.padding(top = 2.dp).clickable { if (!running) offline = !offline },
                )
                Text(
                    text = "当前口径：$days 个交易日 · ${if (offline) "仅缓存" else "可联网补齐"} · 最多 ${BacktestRequest.MAX_SYMBOLS} 只",
                    color = StockColors.Accent,
                    fontSize = NOTE_FONT.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            running = true
                            error = null
                            progress = 0 to pool.symbols.size
                            scope.launch {
                                val outcome = runCatching {
                                    backtester.run(
                                        pool = pool,
                                        strategies = strategies,
                                        request = BacktestRequest(days = days, offline = offline),
                                    ) { done, total -> progress = done to total }
                                }.getOrNull()
                                running = false
                                when (outcome) {
                                    is Outcome.Success -> {
                                        report = outcome.data
                                        store?.save(outcome.data)
                                    }
                                    is Outcome.Failure -> error = describe(outcome)
                                    null -> error = "回测中断：请再跑一次"
                                }
                            }
                        },
                        enabled = !running && pool.symbols.isNotEmpty(),
                    ) {
                        Text(if (running) "回测中…" else "开始回测", fontSize = TITLE_FONT.sp)
                    }
                    Text(
                        text = if (running) {
                            "已载入 ${progress.first}/${progress.second} 只"
                        } else {
                            "${pool.symbols.size} 只样本"
                        },
                        color = StockColors.SubText,
                        fontSize = NOTE_FONT.sp,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                error?.let {
                    Text(
                        text = it,
                        color = StockColors.Accent,
                        fontSize = NOTE_FONT.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                report?.let { ReportBlock(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !running) { Text("关闭", fontSize = BODY_FONT.sp) }
        },
    )
}

/** 窗口选择：三个可点文字，选中那条描字重——比一排 Switch 更省高度。 */
@Composable
private fun WindowRow(selected: Int, enabled: Boolean, onPick: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("窗口", color = StockColors.SubText, fontSize = NOTE_FONT.sp)
        WINDOW_CHOICES.forEach { choice ->
            Text(
                text = "$choice 天",
                color = if (choice == selected) StockColors.Accent else StockColors.SubText,
                fontSize = BODY_FONT.sp,
                fontWeight = if (choice == selected) FontWeight.Medium else FontWeight.Normal,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .clickable(enabled = enabled) { onPick(choice) },
            )
        }
    }
}

/** 结论块：一行话 + 明细。笔数为 0 时只解释原因，不摆一堆 0%。 */
@Composable
private fun ReportBlock(report: PoolBacktestReport) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            text = "上次回测 · ${formatTime(report.ranAt)}",
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
        )
        Text(
            text = report.headline,
            color = if (report.trades > 0 && report.averageReturn >= 0) StockColors.Up else StockColors.Down,
            fontSize = TITLE_FONT.sp,
            fontWeight = FontWeight.Medium,
        )
        DetailLine("窗口", report.windowText)
        DetailLine("策略", report.bindingText)
        DetailLine("样本", "${report.analyzed} 只 · 跳过 ${report.skipped} 只 · 交易 ${report.trades} 笔")
        if (report.trades > 0) {
            DetailLine("平均持有", String.format(Locale.CHINA, "%.1f 个交易日", report.averageDays))
            DetailLine("出场分布", reasonText(report))
        }
        DetailLine("口径", if (report.offline) "仅缓存" else "可联网补齐")
        report.note?.let { DetailLine("说明", it) }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(GAP.dp)) {
        Text(label, color = StockColors.SubText, fontSize = NOTE_FONT.sp)
        Text(value, color = StockColors.Text, fontSize = NOTE_FONT.sp, modifier = Modifier.weight(1f))
    }
}

private fun reasonText(report: PoolBacktestReport): String =
    if (report.byReason.isEmpty()) "—" else report.byReason.entries.joinToString(" · ") { "${it.key} ${it.value}" }

private fun formatTime(millis: Long): String =
    java.time.Instant.ofEpochMilli(millis)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA))

/** 失败原因直接给用户看的那一句话，不暴露内部异常。 */
private fun describe(outcome: Outcome.Failure): String = when (val error = outcome.error) {
    is com.stockpick.core.common.AppError.InvalidConfig -> error.reason
    is com.stockpick.core.common.AppError.DataUnavailable -> error.reason
    else -> "回测失败：$error"
}

/** 池页工具条上用的一行摘要：没跑过显示"—"，跑过显示胜率与 ≥5%。 */
internal fun backtestSummary(report: PoolBacktestReport?): String = when {
    report == null -> "未回测"
    report.trades == 0 -> "回测无信号"
    else -> String.format(
        Locale.CHINA,
        "回测 %d 笔 · 胜率 %.0f%% · ≥5%% %.0f%%",
        report.trades,
        report.winRate * PERCENT,
        report.hitFiveRate * PERCENT,
    )
}
