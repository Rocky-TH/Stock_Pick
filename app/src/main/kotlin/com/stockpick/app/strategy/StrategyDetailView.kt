package com.stockpick.app.strategy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.stockpick.app.ui.StockDetailData
import com.stockpick.app.ui.StockDetailDialog
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.StrategyResult

/**
 * 选股结果详情：转成通用个股面板，行情页与选股页共用同一套展示。
 *
 * 整池跑时结果里不带 K 线，这里按需补一次（命中磁盘缓存，毫秒级）。
 */
@Composable
internal fun StrategyDetailDialog(
    result: StrategyResult,
    onDismiss: () -> Unit,
    barsOf: suspend (String) -> List<DailyBar> = { emptyList() },
) {
    var bars by remember(result.code) { mutableStateOf(result.bars) }
    LaunchedEffect(result.code) {
        if (bars.isEmpty()) bars = runCatching { barsOf(result.code) }.getOrDefault(emptyList())
    }
    StockDetailDialog(
        data = StockDetailData(
            code = result.code,
            name = result.name,
            price = result.last,
            changePct = result.changePct,
            bars = bars,
            score = result.score,
            passed = result.passed,
            metrics = result.metrics,
            signals = result.signals,
            costPrice = result.costPrice,
            pnlPct = result.pnlPct,
            filterNote = result.filterNote,
        ),
        onDismiss = onDismiss,
    )
}
