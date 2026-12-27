package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
 * 六列：名称 | 信息 | 现价 | 涨跌 | 涨跌幅 | 得分。
 *
 * M29 那版把得分做成名称右侧的小字，判分结果和名字抢同一块地方，行内对齐也跟着忽左忽右。
 * 现在名称只留名字，代码/持仓/策略指标这些文字整体搬到第二列，得分独立成列并固定在最右，
 * 四列数字与得分各自成栏，逐条竖线对齐，不用再靠字号和留白硬凑。
 *
 * 宽度账（392dp 屏、两侧 12dp 内边距，可用 368dp）：名称 80 + 信息 70 + 现价 72 + 涨跌 52
 * + 涨跌幅 56 + 得分 38 = 368，恰好铺满。字号全部沿用上一版（名称 14、信息 11、现价 15、
 * 涨跌与涨跌幅 14、得分 11、表头 11），只重排列，不重设字号。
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
private const val W_NAME = 1.56f
private const val W_INFO = 1.36f
private const val W_PRICE = 1.40f
private const val W_CHANGE = 1.02f
private const val W_PCT = 1.10f

/** 得分列固定宽：不吃权重，逐行右边缘落成同一条线，与选股页「得分」列的观感一致。 */
private const val SCORE_W = 38

/**
 * 名称列与信息列右侧留白：这两列装的是文字，不留白会和右边一列的数字糊成一片。
 *
 * 列与列之间的呼吸由左列自己负责，右列的 [CELL_END_PAD] 只保证自己不贴下一列。
 */
private const val NAME_END_PAD = 6

/** 信息列最多三行：指标两段 + 持仓成本，三行 × 13dp 仍在 52dp 行高的可用范围内。 */
private const val INFO_LINES = 3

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
        HeaderCell("名称", W_NAME)
        HeaderCell("信息", W_INFO)
        HeaderCell("现价", W_PRICE)
        HeaderCell("涨跌", W_CHANGE)
        HeaderCell("涨跌幅", W_PCT)
        Text(
            text = "得分",
            color = StockColors.SubText,
            fontSize = HEADER_FONT.sp,
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.width(SCORE_W.dp),
        )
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

/** 一行行情：名称 + 信息 + 现价 + 涨跌额 + 涨跌幅 + 得分，点开看日/周/月 K 线。 */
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
        QuoteInfoCell(data)
        QuoteCell(money(quote.last), priceColor(change), PRICE_STYLE)
        QuoteCell(changeAmount(quote), priceColor(change), CHANGE_STYLE)
        QuoteCell(String.format(Locale.CHINA, "%+.2f%%", change), priceColor(change), PCT_STYLE)
        QuoteScoreCell(data.snap)
    }
    HorizontalDivider(
        color = StockColors.Divider,
        thickness = THIN_DIVIDER.dp,
        modifier = Modifier.padding(start = PAD_H.dp),
    )
}

/**
 * 名称列：只放名字与「持」标记，高度一行，垂直居中。
 *
 * 上一版把得分、指标都堆在这一列，名称行被挤成三行小字，行与行之间的对齐全靠字号硬凑；
 * 现在这一列只回答"这是哪只票"，其余文字一律进第二列，六列左边缘因此每行都落在同一条线上。
 * 入选的票仍用强调色 + 半粗，与选股页 PoolRow 的 NameCell 同一处理。
 */
@Composable
private fun RowScope.QuoteNameCell(data: QuoteRowData) {
    val passed = data.snap?.passed == true
    Row(
        modifier = Modifier.weight(W_NAME).padding(end = NAME_END_PAD.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = data.name,
            color = if (passed) StockColors.Accent else StockColors.Text,
            fontSize = ROW_FONT.sp,
            fontWeight = if (passed) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (data.cost != null) {
            Text(
                text = " 持",
                color = StockColors.Accent,
                fontSize = SUB_FONT.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * 信息列：代码 / 持仓成本 / 策略指标这些文字统一住在这里，最多三行 11sp。
 *
 * 顺序按"策略结论优先"：量比、距高是上次判分的依据，先给；再给持仓成本（颜色表达盈亏方向）；
 * 都没有才显示代码。盈亏百分比不在这一列显示——70dp 宽放不下第三个数，数值在弹窗里。
 *
 * 三行必须写在同一个 Text 里：分成三个 Text 时每块都按字体固有高度（16dp）排版，
 * 三行 48dp 会把行高从 52dp 顶到 60dp，列表里出现"高一行矮一行"；
 * 一个 Text 的多行则按 lineHeight（13dp）排，三行 39dp，加上行内边距仍在 52dp 以内。
 */
@Composable
private fun RowScope.QuoteInfoCell(data: QuoteRowData) {
    Text(
        text = infoText(data),
        fontSize = SUB_FONT.sp,
        lineHeight = SUB_LINE.sp,
        maxLines = INFO_LINES,
        overflow = TextOverflow.Ellipsis,
        // 中文字体自带上下留白，不去掉整块会多出 5dp，三行就顶破 52dp
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        modifier = Modifier.weight(W_INFO).padding(end = NAME_END_PAD.dp),
    )
}

/** 信息列的三行上限见 [INFO_LINES]；每行由 [infoLines] 决定文案与颜色，行间用换行硬切。 */
private fun infoText(data: QuoteRowData): AnnotatedString = buildAnnotatedString {
    infoLines(data).forEachIndexed { index, line ->
        if (index > 0) append("\n")
        withStyle(SpanStyle(color = line.second)) { append(line.first) }
    }
}

/** 信息列的三行上限见 [INFO_LINES]；每行的文案与颜色在这里定，换行由 [infoText] 拼。 */
private fun infoLines(data: QuoteRowData): List<Pair<String, Color>> {
    val lines = mutableListOf<Pair<String, Color>>()
    val metric = data.snap?.metricText.orEmpty().split(" · ").filter { it.isNotBlank() }
    metric.forEach { lines += it to StockColors.SubText }
    if (lines.isEmpty()) {
        data.snap?.signalText?.takeIf { it.isNotBlank() }?.let { lines += it to StockColors.SubText }
    }
    val cost = data.cost
    if (cost != null && cost > 0.0) {
        val pnl = (data.quote.last / cost - 1.0) * PERCENT
        lines += String.format(Locale.CHINA, "持@%.2f", cost) to priceColor(pnl)
    }
    if (lines.isEmpty()) lines += data.quote.code to StockColors.SubText
    return lines.take(INFO_LINES)
}

/**
 * 得分列：最右一列，固定 [SCORE_W] dp、右对齐，入选带 ★ 用强调色，没跑过显示「—」。
 *
 * 不跟系统字体放大（与其它数字列同一口径）：这一列只有 38dp，放大后「★46分」会顶到边。
 */
@Composable
private fun QuoteScoreCell(snap: SymbolSnapshot?) {
    val density = LocalDensity.current
    val passed = snap?.passed == true
    val text = snap
        ?.let { (if (it.passed) "★" else "") + String.format(Locale.CHINA, "%.0f", it.score) + "分" }
        ?: "—"
    CompositionLocalProvider(LocalDensity provides Density(density.density, CELL_FONT_SCALE)) {
        Text(
            text = text,
            color = if (passed) StockColors.Accent else StockColors.SubText,
            fontSize = SUB_FONT.sp,
            fontWeight = if (passed) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.width(SCORE_W.dp),
        )
    }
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
