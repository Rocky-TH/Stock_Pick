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
import com.stockpick.domain.strategy.model.StrategyResult

/**
 * 选股结果详情：转成通用个股面板，行情页与选股页共用同一套展示。
 *
 * 整池跑时结果里不带 K 线，这里按需补一次（命中磁盘缓存，毫秒级）；
 * [details] 负责补分时/换手率/北向等明细，为空则只展示策略侧字段。
 */
@Suppress("LongParameterList") // 面板参数 + 一个可选的明细取数器，拆包反而要新建一层 DTO
@Composable
internal fun StrategyDetailDialog(
    result: StrategyResult,
    onDismiss: () -> Unit,
    barsOf: suspend (String) -> List<DailyBar> = { emptyList() },
    details: MarketDetailRepository? = null,
) {
    var bars by remember(result.code) { mutableStateOf(result.bars) }
    LaunchedEffect(result.code) {
        if (bars.isEmpty()) bars = runCatching { barsOf(result.code) }.getOrDefault(emptyList())
    }
    val loader: ExtrasLoader? = if (details == null) null else { code -> details.load(code) }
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
            hints = result.hints,
        ),
        onDismiss = onDismiss,
        extrasLoader = loader,
    )
}
