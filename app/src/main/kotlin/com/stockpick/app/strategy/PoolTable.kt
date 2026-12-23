package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.strategy.model.StrategyResult
import java.util.Locale

private const val ROW_HEIGHT = 40
private const val HEADER_FONT = 10
private const val NAME_FONT = 12
private const val PRICE_FONT = 13
private const val SIGNAL_FONT = 9
private const val PERCENT = 100.0
private const val SCORE_STRONG = 80.0
private const val SCORE_MID = 60.0
private const val W_NAME = 1.5f
private const val W_PRICE = 0.9f
private const val W_SCORE = 0.7f
private const val W_SIGNAL = 1.1f

/** 单元格样式：权重 + 字号，避免每个格子都传两遍数字。 */
private class CellStyle(val weight: Float, val fontSize: Int)

private val NAME_STYLE = CellStyle(W_NAME, NAME_FONT)
private val PRICE_STYLE = CellStyle(W_PRICE, PRICE_FONT)
private val CHANGE_STYLE = CellStyle(W_PRICE, CHIP_FONT)
private val SCORE_STYLE = CellStyle(W_SCORE, PRICE_FONT)
private val SIGNAL_STYLE = CellStyle(W_SIGNAL, SIGNAL_FONT)
private val HEADER_NAME = CellStyle(W_NAME, HEADER_FONT)
private val HEADER_CELL = CellStyle(W_PRICE, HEADER_FONT)
private val HEADER_SCORE = CellStyle(W_SCORE, HEADER_FONT)
private val HEADER_SIGNAL = CellStyle(W_SIGNAL, HEADER_FONT)

/** 一行的数据：池内成分 + 可选现价 + 可选上次运行结果（没跑过就是 null）。 */
internal class PoolRowData(val entry: UniverseEntry, val quote: Quote?, val result: StrategyResult?)

/** 表头：名称/代码、现价、涨幅、得分、信号；当前排序依据标红。 */
@Composable
internal fun PoolTableHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 12.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCell("名称/代码", HEADER_NAME)
        HeaderCell("现价", HEADER_CELL)
        HeaderCell("涨幅", HEADER_CELL)
        HeaderCell("得分", HEADER_SCORE)
        HeaderCell("信号", HEADER_SIGNAL)
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, style: CellStyle) {
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = style.fontSize.sp,
        modifier = Modifier.weight(style.weight),
    )
}

/** 池内一行：有结果就补上得分与信号，没跑过（或没分析到）只显示行情，不假装有结论。 */
@Composable
internal fun PoolRow(data: PoolRowData, onClick: (StrategyResult) -> Unit) {
    val result = data.result
    val price = data.quote?.last ?: result?.last
    val change = data.quote?.let { changeOf(it) } ?: result?.changePct
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT.dp)
            .then(if (result == null) Modifier else Modifier.clickable { onClick(result) })
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NameCell(data, result)
        CellText(
            price?.let(::money) ?: "--",
            price?.let { priceColor(change ?: 0.0) } ?: StockColors.SubText,
            PRICE_STYLE,
        )
        CellText(change?.let(::pctText) ?: "--", change?.let(::priceColor) ?: StockColors.SubText, CHANGE_STYLE)
        CellText(result?.let { String.format(Locale.CHINA, "%.0f", it.score) } ?: "--", scoreColor(result), SCORE_STYLE)
        SignalCell(result)
    }
    HorizontalDivider(
        color = StockColors.Divider,
        thickness = THIN_DIVIDER.dp,
        modifier = Modifier.padding(start = 12.dp),
    )
}

@Composable
private fun RowScope.NameCell(data: PoolRowData, result: StrategyResult?) {
    Column(modifier = Modifier.weight(NAME_STYLE.weight)) {
        Text(
            text = data.entry.name.ifBlank { data.entry.symbol },
            color = if (result?.passed == true) StockColors.Accent else StockColors.Text,
            fontSize = NAME_STYLE.fontSize.sp,
            fontWeight = if (result?.passed == true) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = result?.pnlPct?.let {
            val cost = money(result.costPrice ?: 0.0)
            "持 @$cost ${String.format(Locale.CHINA, "%+.1f%%", it)}"
        } ?: data.entry.symbol
        Text(
            text = sub,
            color = if (result?.costPrice != null) priceColor(result.pnlPct ?: 0.0) else StockColors.SubText,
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
        maxLines = 1,
        modifier = Modifier.weight(style.weight),
    )
}

/** 信号列：入选/未入选 + 命中的标签；没有结果时给出相处建议（先跑一次）。 */
@Composable
private fun RowScope.SignalCell(result: StrategyResult?) {
    Column(modifier = Modifier.weight(SIGNAL_STYLE.weight)) {
        if (result == null) {
            Text("—", color = StockColors.SubText, fontSize = SIGNAL_STYLE.fontSize.sp)
            return@Column
        }
        Text(
            text = if (result.passed) "入选" else "未入选",
            color = if (result.passed) StockColors.Accent else StockColors.SubText,
            fontSize = SIGNAL_STYLE.fontSize.sp,
            fontWeight = if (result.passed) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
        val note = result.signals.joinToString("·") { it.label }.ifBlank { result.filterNote.orEmpty() }
        if (note.isNotBlank()) {
            Text(
                text = note,
                color = StockColors.SubText,
                fontSize = SIGNAL_FONT.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 现价相对昨收的涨跌幅（百分数）。 */
internal fun changeOf(quote: Quote): Double =
    if (quote.prevClose <= 0.0) 0.0 else (quote.last / quote.prevClose - 1.0) * PERCENT

/** 高分红字、中等深色、偏弱灰字；没跑过就是灰字。 */
private fun scoreColor(result: StrategyResult?): Color = when {
    result == null -> StockColors.SubText
    result.score >= SCORE_STRONG -> StockColors.Accent
    result.score >= SCORE_MID -> StockColors.Text
    else -> StockColors.SubText
}

/** 两位小数价格。 */
internal fun money(value: Double): String = String.format(Locale.CHINA, "%.2f", value)

/** 值本身已是百分数（如 -1.77 表示 -1.77%）。 */
internal fun pctText(percent: Double): String = String.format(Locale.CHINA, "%+.2f%%", percent)
