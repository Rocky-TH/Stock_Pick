package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.domain.strategy.model.StrategyResult
import java.util.Locale

private const val ROW_HEIGHT = 58
private const val HEADER_FONT = 11
private const val PRICE_FONT = 14
private const val SIGNAL_FONT = 10
private const val HINT_FONT = 9
private const val PERCENT = 100.0
private const val SCORE_STRONG = 80.0
private const val SCORE_MID = 60.0
private const val W_NAME = 1.5f
private const val W_PRICE = 0.9f
private const val W_SCORE = 0.7f
private const val W_SIGNAL = 1.2f

/** 单元格样式：权重 + 字号，避免每个格子都传两遍数字。 */
private class CellStyle(val weight: Float, val fontSize: Int)

private val NAME_STYLE = CellStyle(W_NAME, ROW_FONT)
private val PRICE_STYLE = CellStyle(W_PRICE, PRICE_FONT)
private val CHANGE_STYLE = CellStyle(W_PRICE, CHIP_FONT)
private val SCORE_STYLE = CellStyle(W_SCORE, PRICE_FONT)
private val SIGNAL_STYLE = CellStyle(W_SIGNAL, SIGNAL_FONT)
private val HEADER_NAME = CellStyle(W_NAME, HEADER_FONT)
private val HEADER_CELL = CellStyle(W_PRICE, HEADER_FONT)

@Composable
internal fun StrategyHeaderRow(state: StrategyUiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCell("名称/代码", HEADER_NAME, active = false)
        HeaderCell("现价", HEADER_CELL, active = false)
        HeaderCell("涨幅", HEADER_CELL, active = state.sort == ResultSort.CHANGE)
        HeaderCell("得分", CellStyle(W_SCORE, HEADER_FONT), active = state.sort == ResultSort.SCORE)
        HeaderCell("信号", CellStyle(W_SIGNAL, HEADER_FONT), active = false)
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, style: CellStyle, active: Boolean) {
    Text(
        text = if (active) "$text↓" else text,
        color = if (active) StockColors.Accent else StockColors.SubText,
        fontSize = style.fontSize.sp,
        modifier = Modifier.weight(style.weight),
    )
}

@Composable
internal fun StrategyResultList(state: StrategyUiState) {
    val results = state.visibleResults
    LazyColumn(modifier = Modifier.fillMaxWidth().background(StockColors.Card)) {
        if (results.isEmpty() && !state.running) {
            item { EmptyHint(state.report == null) }
        }
        items(results, key = { it.code }) { result ->
            ResultRow(result, onClick = { state.openDetail(result) })
        }
        if (state.hiddenCount > 0) {
            item { HiddenHint(state.hiddenCount) }
        }
    }
}

@Composable
private fun EmptyHint(firstRun: Boolean) {
    Text(
        text = if (firstRun) "选好股票池与数量，点「运行策略」开始分析" else "没有符合条件的结果",
        color = StockColors.SubText,
        fontSize = ROW_FONT.sp,
        modifier = Modifier.padding(16.dp),
    )
}

@Composable
private fun HiddenHint(count: Int) {
    Text(
        text = "仅显示前 $MAX_ROWS 条，其余 $count 条已省略；可切换「只看入选」缩小范围",
        color = StockColors.SubText,
        fontSize = HEADER_FONT.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
private fun ResultRow(result: StrategyResult, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NameCell(result)
        CellText(money(result.last), priceColor(result.changePct), PRICE_STYLE)
        CellText(pctText(result.changePct), priceColor(result.changePct), CHANGE_STYLE)
        CellText(String.format(Locale.CHINA, "%.0f", result.score), scoreColor(result.score), SCORE_STYLE)
        SignalText(result)
    }
    HorizontalDivider(
        color = StockColors.Divider,
        thickness = THIN_DIVIDER.dp,
        modifier = Modifier.padding(start = 12.dp),
    )
}

@Composable
private fun RowScope.NameCell(result: StrategyResult) {
    Column(modifier = Modifier.weight(NAME_STYLE.weight)) {
        Text(result.name, color = StockColors.Text, fontSize = NAME_STYLE.fontSize.sp, maxLines = 1)
        val sub = result.pnlPct?.let {
            "持 @${money(result.costPrice ?: 0.0)} ${String.format(Locale.CHINA, "%+.1f%%", it)}"
        } ?: result.code
        Text(
            text = sub,
            color = if (result.costPrice != null) priceColor(result.pnlPct ?: 0.0) else StockColors.SubText,
            fontSize = HEADER_FONT.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun RowScope.CellText(text: String, color: Color, style: CellStyle) {
    Text(
        text = text,
        color = color,
        fontSize = style.fontSize.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (style.weight == W_SCORE) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.weight(style.weight),
    )
}

@Composable
private fun RowScope.SignalText(result: StrategyResult) {
    Column(modifier = Modifier.weight(SIGNAL_STYLE.weight)) {
        Text(
            text = result.signals.joinToString("·") { it.label }.ifBlank { if (result.passed) "入选" else "—" },
            color = if (result.signals.isEmpty()) StockColors.SubText else StockColors.Accent,
            fontSize = SIGNAL_STYLE.fontSize.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (result.hints.isNotEmpty()) {
            Text(
                text = "策略 ${result.hints.size} 条 · 命中 ${result.hints.count { it.hit }} 条",
                color = StockColors.SubText,
                fontSize = HINT_FONT.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 高分红字、中等深色、偏弱灰字，扫一眼就能分出梯队。 */
private fun scoreColor(score: Double): Color = when {
    score >= SCORE_STRONG -> StockColors.Accent
    score >= SCORE_MID -> StockColors.Text
    else -> StockColors.SubText
}

/** 两位小数价格。 */
internal fun money(value: Double): String = String.format(Locale.CHINA, "%.2f", value)

/** 值本身已是百分数（如 -1.77 表示 -1.77%）。 */
internal fun pctText(percent: Double): String = String.format(Locale.CHINA, "%+.2f%%", percent)

/** 比值（如 0.357 表示 +35.7%）。 */
internal fun ratioText(ratio: Double): String = String.format(Locale.CHINA, "%+.2f%%", ratio * PERCENT)

internal fun maText(ma5: Double, ma20: Double, ma60: Double): String =
    "${money(ma5)} / ${money(ma20)} / ${money(ma60)}"
