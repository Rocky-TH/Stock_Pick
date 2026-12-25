package com.stockpick.app.strategy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.app.ui.ExtrasLoader
import com.stockpick.app.ui.StockDetailData
import com.stockpick.app.ui.StockDetailDialog
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.SignalTag

/**
 * 上次运行的结论弹窗：**打开的是同一个股票面板**，结论作为面板的下半部分展示。
 *
 * M25 之前点"只有快照"的行会开一个纯文本弹窗（没有 K 线、没有分时、没有指标网格），
 * 与行情页点开同一只票看到的不一致。现在两条入口都走 [StockDetailDialog]：
 * 上半部分是股票本身（分时/日周月 K、指标），下半部分是上次运行的得分、信号与逐条判定。
 *
 * [barsOf] 按需补日线（命中本地缓存，毫秒级）；[details] 负责分时/档案/北向。
 */
@Suppress("LongParameterList") // 面板所需的三样输入：快照、关闭回调、两个取数器，拆包只会多一层 DTO
@Composable
internal fun SnapshotStockDialog(
    snap: SymbolSnapshot,
    onDismiss: () -> Unit,
    barsOf: suspend (String) -> List<DailyBar> = { emptyList() },
    details: MarketDetailRepository? = null,
) {
    var bars by remember(snap.code) { mutableStateOf<List<DailyBar>>(emptyList()) }
    LaunchedEffect(snap.code) {
        bars = runCatching { barsOf(snap.code) }.getOrDefault(emptyList())
    }
    val loader: ExtrasLoader? = if (details == null) null else { code -> details.load(code) }
    StockDetailDialog(
        data = StockDetailData(
            code = snap.code,
            name = snap.name,
            price = snap.last,
            changePct = snap.changePct,
            bars = bars,
            score = snap.score,
            passed = snap.passed,
            metrics = snap.metrics?.toMetrics(),
            signals = snap.signals.mapNotNull(::signalTagOf),
            costPrice = snap.costPrice,
            pnlPct = snap.pnlPct,
            filterNote = snap.filterNote,
            stamp = "上次运行 ${snap.timeText} · ${snap.poolName.ifBlank { "—" }}",
            hints = snap.hints.map { it.toHint() },
        ),
        onDismiss = onDismiss,
        extrasLoader = loader,
    )
}

/** 快照里的信号只存了标签，回读时按标签还原枚举，认不出的直接忽略。 */
private fun signalTagOf(label: String): SignalTag? =
    SignalTag.values().firstOrNull { it.label == label }
