package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.app.strategy.SymbolSnapshot
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.spi.KlineSource
import java.util.Locale

/**
 * 列宽与字号：与选股页 PoolTable 同一套数，两页切来切时文字不再左右跳。
 *
 * 旧版表头 12sp、行左右 10dp、上下 4dp，数字列没有尾部留白也不锁 fontScale；
 * 系统字体一放大，「+1234.56」就把「+3.21%」挤成「+3.2…」。现在表头 11sp、
 * 行 12/6、数字列 fontScale 钉 1.0 并留 4dp 尾巴，权重也给足：名称 1.45、
 * 现价 1.15、涨跌 0.95、涨跌幅 1.05（合计 4.6，名称列约占三分之一）。
 */
private const val ROW_HEIGHT = 52
private const val HEADER_FONT = 11
private const val ROW_FONT = 14
private const val PRICE_FONT = 15
private const val SUB_FONT = 11
private const val SUB_LINE = 13
private const val PERCENT = 100.0
private const val QUOTE_LIMIT = 90
private const val THIN_DIVIDER = 0.5
private const val PAD_H = 12
private const val ROW_PAD_V = 6
private const val CELL_END_PAD = 4
private const val W_NAME = 1.45f
private const val W_PRICE = 1.15f
private const val W_CHANGE = 0.95f
private const val W_PCT = 1.05f

/**
 * 名称列右侧留白：得分小字贴在列尾，不留白就和现价糊成「46分7.69」。
 *
 * 选股页的得分是独立窄列，天然有间隔；行情页按 M27 的定案把得分留在名称右侧小字，
 * 于是列尾必须自己留一口气——这口气是 6dp，比数字列内部的 4dp 尾距更宽一档。
 */
private const val NAME_END_PAD = 6

/** 数字列样式：权重 + 字号，免得每个格子都摊两个参数。 */
private class CellStyle(val weight: Float, val fontSize: Int)

private val PRICE_STYLE = CellStyle(W_PRICE, PRICE_FONT)
private val CHANGE_STYLE = CellStyle(W_CHANGE, ROW_FONT)
private val PCT_STYLE = CellStyle(W_PCT, ROW_FONT)

/** 数字列不吃系统字体放大：列宽按 1.0 配死，与选股页口径一致。 */
private const val CELL_FONT_SCALE = 1.0f

/** 行情页依赖，打包传入避免参数越堆越多。 */
internal class QuoteDeps(
    val router: SourceRouter,
    val universe: StockUniverse,
    val klines: KlineSource,
    val details: MarketDetailRepository,
)

/** 弹窗要展示的标的：代码、名称、当前报价（可能还没刷出来）、持仓成本与上次策略快照。 */
internal data class QuoteTarget(
    val code: String,
    val name: String,
    val quote: Quote?,
    val cost: Double? = null,
    val snap: SymbolSnapshot? = null,
)

/**
 * 行数据：报价 + 名称 + 可选持仓成本 + 可选上次策略快照。
 *
 * 快照来自选股页落盘的逐票结果：行情页不必重新跑策略，也能一眼看到"这只票上次跑出多少分、有没有入选"。
 */
internal data class QuoteRowData(
    val quote: Quote,
    val name: String,
    val cost: Double?,
    val snap: SymbolSnapshot? = null,
)

@Composable
internal fun QuoteHeaderRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = PAD_H.dp, vertical = ROW_PAD_V.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCell("名称/代码", W_NAME)
        HeaderCell("现价", W_PRICE)
        HeaderCell("涨跌", W_CHANGE)
        HeaderCell("涨跌幅", W_PCT)
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, weight: Float) {
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = HEADER_FONT.sp,
        maxLines = 1,
        modifier = Modifier.weight(weight),
    )
}

/** 一行行情：名称/代码 + 现价 + 涨跌额 + 涨跌幅，点开看日/周/月 K 线。 */
@Composable
internal fun QuoteRow(data: QuoteRowData, onClick: () -> Unit) {
    val quote = data.quote
    val change = changeOf(quote)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // heightIn：系统字体放大时行高跟着长，副标题不会被切掉一半
            .heightIn(min = ROW_HEIGHT.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = PAD_H.dp, vertical = ROW_PAD_V.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QuoteNameCell(data)
        QuoteCell(money(quote.last), priceColor(change), PRICE_STYLE)
        QuoteCell(changeAmount(quote), priceColor(change), CHANGE_STYLE)
        QuoteCell(String.format(Locale.CHINA, "%+.2f%%", change), priceColor(change), PCT_STYLE)
    }
    HorizontalDivider(
        color = StockColors.Divider,
        thickness = THIN_DIVIDER.dp,
        modifier = Modifier.padding(start = PAD_H.dp),
    )
}

/**
 * 名称列：第一行「名称 + 持仓标记 + 右侧小字得分」，第二行持仓盈亏或代码，第三行策略关键指标。
 *
 * M27 起策略结论不再占一整行：`★46分` 贴在名称右侧，一眼能看出有没有入选。
 * 运行时间与得分构成不在这行铺开（一列只有 ~120dp，挤三行会互相截断），
 * 点开个股弹窗里的「上次运行 …」一行照样能看到完整来源。
 *
 * 入选的票名称用强调色 + 半粗，与选股页 PoolRow 的 NameCell 同一处理：
 * 两页看同一只票，"是否入选"的视觉信号必须一样。
 */
@Composable
private fun RowScope.QuoteNameCell(data: QuoteRowData) {
    val cost = data.cost
    // 成本与盈亏一起算：有成本才有盈亏，拆成两个可空值反而要多判一次
    val holding = cost?.let { it to (data.quote.last / it - 1.0) * PERCENT }
    val snap = data.snap
    val passed = snap?.passed == true
    Column(modifier = Modifier.weight(W_NAME).padding(end = NAME_END_PAD.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = data.name,
                color = if (passed) StockColors.Accent else StockColors.Text,
                fontSize = ROW_FONT.sp,
                fontWeight = if (passed) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (holding != null) HeldTag()
            snap?.let { ScoreBadge(it) }
        }
        if (holding != null) {
            SubLine(
                String.format(Locale.CHINA, "持 @%.2f  %+.1f%%", holding.first, holding.second),
                priceColor(holding.second),
            )
        }
        if (snap != null) {
            val detail = snap.metricText.ifBlank { snap.signalText }
            if (detail.isNotBlank()) SubLine(detail, StockColors.SubText)
        } else if (holding == null) {
            SubLine(data.quote.code, StockColors.SubText)
        }
    }
}

/** 名称右侧的结论小字：入选带星号用强调色，未选用次要色；只放得分，不放时间。 */
@Composable
private fun ScoreBadge(snap: SymbolSnapshot) {
    Text(
        text = (if (snap.passed) "★" else "") + String.format(Locale.CHINA, "%.0f", snap.score) + "分",
        color = if (snap.passed) StockColors.Accent else StockColors.SubText,
        fontSize = SUB_FONT.sp,
        maxLines = 1,
        modifier = Modifier.padding(start = 3.dp),
    )
}

/** 二级字：固定紧凑行高，系统字体放大时行间也不会被默认段距拉开。 */
@Composable
private fun SubLine(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = SUB_FONT.sp,
        lineHeight = SUB_LINE.sp,
        maxLines = 1,
    )
}

@Composable
private fun HeldTag() {
    Text(
        text = " 持",
        color = StockColors.Accent,
        fontSize = SUB_FONT.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/** 数字列：锁 fontScale、右对齐留 4dp 尾巴，与选股页 CellText 同一处理。 */
@Composable
private fun RowScope.QuoteCell(text: String, color: Color, style: CellStyle) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, CELL_FONT_SCALE)) {
        Text(
            text = text,
            color = color,
            fontSize = style.fontSize.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.weight(style.weight).padding(end = CELL_END_PAD.dp),
        )
    }
}

/** 详情弹窗：补一次日线再交给统一的 [StockDetailDialog]（含档案、分时、北向扩展）。 */
@Composable
internal fun QuoteDetail(deps: QuoteDeps, target: QuoteTarget, onDismiss: () -> Unit) {
    var bars by remember(target.code) { mutableStateOf<List<DailyBar>>(emptyList()) }
    LaunchedEffect(target.code) {
        bars = runCatching { deps.klines.daily(target.code, QUOTE_LIMIT) }.getOrNull()
            ?.let { (it as? Outcome.Success)?.data?.bars }
            .orEmpty()
    }
    val quote = target.quote
    val price = quote?.last ?: 0.0
    val cost = target.cost
    val snap = target.snap
    StockDetailDialog(
        data = StockDetailData(
            code = target.code,
            name = target.name,
            price = price,
            changePct = quote?.let { changeOf(it) } ?: 0.0,
            bars = bars,
            // 上次运行落盘的明细：行情页点开也能看到得分构成、指标与逐条判定
            score = snap?.score,
            passed = snap?.passed,
            metrics = snap?.metrics?.toMetrics(),
            signals = snap?.signals.orEmpty().mapNotNull(::signalTagOf),
            costPrice = cost ?: snap?.costPrice,
            pnlPct = cost?.takeIf { it > 0.0 }?.let { (price / it - 1.0) * PERCENT } ?: snap?.pnlPct,
            filterNote = snap?.filterNote,
            // 列表里省掉了时间戳，弹窗这一行补回来：得分对应哪次运行、哪个池，一眼可查
            stamp = snap?.let { "上次运行 ${it.timeText} · ${it.poolName.ifBlank { "股票池" }}" },
            hints = snap?.hints.orEmpty().map { it.toHint() },
        ),
        onDismiss = onDismiss,
        extrasLoader = deps.details::load,
    )
}

/** 快照里的信号只存了标签，回读时按标签还原枚举，认不出的直接忽略。 */
private fun signalTagOf(label: String): SignalTag? =
    SignalTag.values().firstOrNull { it.label == label }

internal fun changeOf(quote: Quote): Double =
    if (quote.prevClose <= 0.0) 0.0 else (quote.last / quote.prevClose - 1.0) * PERCENT

/** 涨跌额：现价 − 昨收，带符号两位小数。 */
private fun changeAmount(quote: Quote): String =
    String.format(Locale.CHINA, "%+.2f", quote.last - quote.prevClose)

internal fun money(value: Double): String = String.format(Locale.CHINA, "%.2f", value)
