package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.spi.UniverseEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val NAME_FONT = 11
private const val SUB_FONT = 10
private const val PREVIEW_ROW_HEIGHT = 21
private const val PERCENT = 100.0
private const val SECOND = 1000.0
private const val W_NAME = 1.6f
private const val W_CELL = 0.7f
private const val TIME_PATTERN = "MM-dd HH:mm"

/**
 * 选中股票池后的即时预览：池里有几只、各自现在多少钱，以及这个池上次跑出来的结果。
 *
 * 目的很直接——切了池就能判断"这个池值不值得现在跑"，不必先跑一遍再回头对比。
 * 默认展开（用户刚点池，就是想看池里有什么），点标题可收起给结果列表腾地方。
 */
@Composable
internal fun PoolPreviewCard(state: StrategyUiState, onRun: () -> Unit) {
    val pool = state.pools.firstOrNull { it.id == state.selectedPoolId } ?: return
    Column(modifier = Modifier.fillMaxWidth().background(StockColors.Card)) {
        PreviewHead(state, pool.name)
        if (state.previewOpen) PreviewBody(state, onRun)
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

/** 标题行：池名与上次摘要 + ▾/▴，整行可点。 */
@Composable
private fun PreviewHead(state: StrategyUiState, poolName: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { state.togglePreview() }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = previewHeadline(state, poolName),
            color = StockColors.Text,
            fontSize = NAME_FONT.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (state.previewOpen) "▴ 收起" else "▾ 展开",
            color = StockColors.Accent,
            fontSize = SUB_FONT.sp,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/** 展开后的池内预览：逐行现价 + 溢出提示 + 上次运行块。 */
@Composable
private fun PreviewBody(state: StrategyUiState, onRun: () -> Unit) {
    state.preview.forEach { entry -> PreviewRow(entry, state.previewQuotes[entry.symbol]) }
    if (state.previewTotal > state.preview.size) {
        PreviewNote("其余 ${state.previewTotal - state.preview.size} 只：到「我的 → 股票池」进池查看全部")
    }
    if (state.previewTotal == 0) {
        PreviewNote("这个池还没有股票：进池用「搜索添加」挑几只再回来")
    }
    LastRunBlock(state, onRun)
}

@Composable
private fun PreviewNote(text: String) {
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = SUB_FONT.sp,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
    )
}

/** 标题行：池名 + 只数 + 上次运行的一句话摘要。 */
private fun previewHeadline(state: StrategyUiState, poolName: String): String {
    val head = "$poolName · 池内 ${state.previewTotal} 只"
    val last = state.lastForPool ?: return "$head · 还没跑过"
    val time = SimpleDateFormat(TIME_PATTERN, Locale.CHINA).format(Date(last.ranAt))
    return "$head · 上次 $time 入选 ${last.picked}/${last.analyzed}"
}

/** 一行预览：名称 + 现价 + 涨跌幅；没有报价就只显示代码，不假装有数。 */
@Composable
private fun PreviewRow(entry: UniverseEntry, quote: com.stockpick.core.model.Quote?) {
    val change = quote?.let { if (it.prevClose <= 0.0) 0.0 else (it.last / it.prevClose - 1.0) * PERCENT } ?: 0.0
    Row(
        modifier = Modifier.fillMaxWidth().height(PREVIEW_ROW_HEIGHT.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = entry.name.ifBlank { entry.symbol },
            color = StockColors.Text,
            fontSize = NAME_FONT.sp,
            maxLines = 1,
            modifier = Modifier.weight(W_NAME),
        )
        Text(
            text = entry.symbol,
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            maxLines = 1,
            modifier = Modifier.weight(W_NAME),
        )
        Text(
            text = quote?.let { String.format(Locale.CHINA, "%.2f", it.last) } ?: "--",
            color = quote?.let { priceColor(change) } ?: StockColors.SubText,
            fontSize = NAME_FONT.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(W_CELL),
        )
        Text(
            text = quote?.let { String.format(Locale.CHINA, "%+.2f%%", change) } ?: "--",
            color = quote?.let { priceColor(change) } ?: StockColors.SubText,
            fontSize = NAME_FONT.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(W_CELL),
        )
    }
}

/** 上次运行：一句话 + 需要时展开名单与规则，避免默认把所有代码铺满屏幕。 */
@Composable
private fun LastRunBlock(state: StrategyUiState, onRun: () -> Unit) {
    val last = state.lastForPool
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (last == null) {
                "这个池还没跑过"
            } else {
                "上次运行 ${last.elapsedMs / SECOND}s · 入选 ${last.picked} 只"
            },
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        LastRunAction(state, hasLast = last != null, onRun = onRun)
    }
    if (state.lastRunOpen && last != null) {
        LastRunDetail(codesText = last.codes, rulesText = last.rulesText)
        Spacer(Modifier.height(2.dp))
    }
}

/** 右侧动作：没跑过就「现在跑一次」，跑过就切换入选名单。 */
@Composable
private fun LastRunAction(state: StrategyUiState, hasLast: Boolean, onRun: () -> Unit) {
    val text = when {
        !hasLast -> "▸ 现在跑一次"
        state.lastRunOpen -> "▴ 收起名单"
        else -> "▾ 入选名单"
    }
    Text(
        text = text,
        color = StockColors.Accent,
        fontSize = SUB_FONT.sp,
        modifier = Modifier
            .clickable { if (hasLast) state.toggleLastRun() else onRun() }
            .padding(2.dp),
    )
}

/** 展开内容：入选代码 + 当时规则。 */
@Composable
private fun LastRunDetail(codesText: List<String>, rulesText: String) {
    Text(
        text = if (codesText.isEmpty()) {
            "上次没有入选的股票"
        } else {
            "入选代码：${codesText.joinToString(" ") { it.substringBefore('.') }}"
        },
        color = StockColors.Text,
        fontSize = SUB_FONT.sp,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
    )
    Text(
        text = "当时规则：$rulesText",
        color = StockColors.SubText,
        fontSize = SUB_FONT.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 1.dp),
    )
}
