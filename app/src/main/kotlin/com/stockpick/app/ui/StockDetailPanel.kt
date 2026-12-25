package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stockpick.app.detail.DetailExtras
import com.stockpick.app.strategy.KlineChart
import com.stockpick.app.strategy.KlinePeriod
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.model.StrategyHint
import com.stockpick.domain.strategy.model.StrategyMetrics
import java.util.Locale

/** 个股详情要展示的全部字段；行情页与选股页共用，缺的字段传 null。 */
internal data class StockDetailData(
    val code: String,
    val name: String,
    val price: Double,
    val changePct: Double,
    val bars: List<DailyBar> = emptyList(),
    val score: Double? = null,
    val passed: Boolean? = null,
    val metrics: StrategyMetrics? = null,
    val signals: List<SignalTag> = emptyList(),
    val costPrice: Double? = null,
    val pnlPct: Double? = null,
    /** 条件筛选的淘汰理由；空表示没被条件筛掉。 */
    val filterNote: String? = null,
    /** 策略结论的来源行（「上次运行 12-25 20:39 · MyPool」）；空表示本次没有落盘结论可回显。 */
    val stamp: String? = null,
    /** 按生效策略逐条判定的提示；空表示本次运行没有逐条信息（如行情页打开）。 */
    val hints: List<StrategyHint> = emptyList(),
    /** 以下三项由 [extrasLoader] 异步补齐，传 null 表示这块不展示。 */
    val profile: StockProfile? = null,
    val intraday: IntradaySeries? = null,
    val northbound: NorthboundHolding? = null,
)

/** 明细取数器：按代码拉档案/分时/北向，返回 null 表示这块不展示。 */
internal typealias ExtrasLoader = suspend (String) -> DetailExtras

/** 图表区的四种视图：分时是独立数据，日/周/月由同一份日线聚合。 */
private enum class ChartMode(val label: String, val period: KlinePeriod?) {
    INTRADAY("分时", null),
    DAY("日K", KlinePeriod.DAY),
    WEEK("周K", KlinePeriod.WEEK),
    MONTH("月K", KlinePeriod.MONTH),
}

private const val PERCENT = 100.0
private const val TITLE_FONT = 15
private const val PRICE_FONT = 26
private const val CHANGE_FONT = 13
private const val CHIP_FONT = 12
private const val LABEL_FONT = 11
private const val VALUE_FONT = 12
private const val DIALOG_WIDTH = 0.96f
private const val DIALOG_HEIGHT = 0.86f
private const val DIVIDER = 0.5f
private const val CORNER = 8
private const val LABEL_WIDTH = 74
private const val CELL_WEIGHT = 1f
private const val PAIR_SIZE = 2
private const val VOLUME_WAN = 10_000.0
private const val YI = 100_000_000.0

/**
 * 同花顺式个股详情：大字价格 + 涨跌幅、分时/日/周/月切换、图表 + 成交量、指标网格。
 * 用人造的整屏弹窗代替 AlertDialog，避免图表与指标被挤成一条缝。
 *
 * [extrasLoader] 负责取档案明细/分时/北向；为空则只显示外部传入的字段。
 */
@Composable
internal fun StockDetailDialog(
    data: StockDetailData,
    onDismiss: () -> Unit,
    extrasLoader: ExtrasLoader? = null,
) {
    var mode by remember(data.code) { mutableStateOf(ChartMode.INTRADAY) }
    var extras by remember(data.code) { mutableStateOf<DetailExtras?>(null) }
    LaunchedEffect(data.code, extrasLoader) {
        if (extrasLoader != null) {
            extras = runCatching { extrasLoader.invoke(data.code) }.getOrNull()
        }
    }

    val view = data.withExtras(extras)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(CORNER.dp),
            color = StockColors.Card,
            modifier = Modifier.fillMaxWidth(DIALOG_WIDTH).fillMaxHeight(DIALOG_HEIGHT),
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                TitleBar(view, onDismiss)
                HorizontalDivider(color = StockColors.Divider, thickness = DIVIDER.dp)
                PriceHeader(view)
                ChartModeRow(mode) { mode = it }
                ChartArea(view, mode)
                HorizontalDivider(color = StockColors.Divider, thickness = DIVIDER.dp)
                InfoGrid(view)
                SignalLine(view)
                HintSection(view)
            }
        }
    }
}

/** 外部字段优先（行情页最新价更准），缺的价格/涨跌幅用档案兜底。 */
private fun StockDetailData.withExtras(extras: DetailExtras?): StockDetailData {
    if (extras == null) return this
    val p = extras.profile
    return copy(
        price = if (price > 0.0) price else p?.price ?: 0.0,
        changePct = if (price > 0.0) changePct else p?.changePct ?: 0.0,
        profile = p,
        intraday = extras.intraday,
        northbound = extras.northbound,
    )
}

@Composable
private fun TitleBar(data: StockDetailData, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(data.name, color = StockColors.Text, fontSize = TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
            val industry = data.profile?.industry.orEmpty()
            Text(
                text = if (industry.isBlank()) data.code else "${data.code} · $industry",
                color = StockColors.SubText,
                fontSize = LABEL_FONT.sp,
            )
        }
        Text(
            text = "关闭",
            color = StockColors.SubText,
            fontSize = CHIP_FONT.sp,
            modifier = Modifier.clickable(onClick = onDismiss).padding(6.dp),
        )
    }
}

@Composable
private fun PriceHeader(data: StockDetailData) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = String.format(Locale.CHINA, "%.2f", data.price),
            color = priceColor(data.changePct),
            fontSize = PRICE_FONT.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = String.format(
                Locale.CHINA,
                "  %+.2f  %+.2f%%",
                data.price * data.changePct / (PERCENT + data.changePct),
                data.changePct,
            ),
            color = priceColor(data.changePct),
            fontSize = CHANGE_FONT.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Spacer(Modifier.weight(1f))
        data.score?.let { ScoreBadge(it) }
    }
}

@Composable
private fun ScoreBadge(score: Double) {
    Surface(color = StockColors.AccentSoft, shape = RoundedCornerShape(CORNER.dp)) {
        Text(
            text = String.format(Locale.CHINA, "得分 %.0f", score),
            color = StockColors.Accent,
            fontSize = CHIP_FONT.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** 视图切换：分时 + 三种 K 线，选中红字红底。 */
@Composable
private fun ChartModeRow(selected: ChartMode, onSelect: (ChartMode) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChartMode.entries.forEach { mode ->
            val active = mode == selected
            Text(
                text = mode.label,
                color = if (active) StockColors.Accent else StockColors.SubText,
                fontSize = CHIP_FONT.sp,
                modifier = Modifier
                    .background(if (active) StockColors.AccentSoft else Color.Transparent, RoundedCornerShape(3.dp))
                    .clickable { onSelect(mode) }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun ChartArea(data: StockDetailData, mode: ChartMode) {
    val period = mode.period
    when {
        period == null -> {
            val series = data.intraday
            if (series == null || series.points.isEmpty()) {
                Hint("分时暂无数据（休市时显示最近一个交易日）")
            } else {
                IntradayChart(series, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
        data.bars.isEmpty() -> Hint("日线加载中…")
        else -> KlineChart(data.bars, period, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = LABEL_FONT.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** 指标两列网格：行情明细在前，策略指标次之，结论类信息最后。 */
@Composable
private fun InfoGrid(data: StockDetailData) {
    val pairs = mutableListOf<Pair<String, String>>()
    data.profile?.let { p -> pairs += profilePairs(p) }
    pairs += "北向持股" to northboundText(data.northbound)
    data.score?.let { pairs += "综合得分" to String.format(Locale.CHINA, "%.1f", it) }
    data.passed?.let { pairs += "结论" to if (it) "入选" else "观察" }
    pairs += "持仓成本" to (data.costPrice?.let { String.format(Locale.CHINA, "%.2f", it) } ?: "未持仓")
    pairs += "持仓盈亏" to (data.pnlPct?.let { String.format(Locale.CHINA, "%+.2f%%", it) } ?: "—")
    data.metrics?.let { metrics ->
        pairs += "MA5" to String.format(Locale.CHINA, "%.2f", metrics.ma5)
        pairs += "MA20" to String.format(Locale.CHINA, "%.2f", metrics.ma20)
        pairs += "MA60" to String.format(Locale.CHINA, "%.2f", metrics.ma60)
        pairs += "5日动量" to String.format(Locale.CHINA, "%+.2f%%", metrics.momentum5 * PERCENT)
        pairs += "60日位置" to String.format(Locale.CHINA, "%.0f%%", metrics.position * PERCENT)
        pairs += "60日回撤" to String.format(Locale.CHINA, "%.1f%%", -metrics.drawdownPct)
    }
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        pairs.chunked(PAIR_SIZE).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                row.forEach { (label, value) -> InfoCell(label, value, Modifier.weight(CELL_WEIGHT)) }
                if (row.size < PAIR_SIZE) Spacer(Modifier.weight(CELL_WEIGHT))
            }
        }
    }
}

/** 档案里的当日行情明细：量、额、换手、振幅、估值。0 值不展示，避免满屏 0.00。 */
private fun profilePairs(p: StockProfile): List<Pair<String, String>> {
    val pairs = mutableListOf<Pair<String, String>>()
    if (p.open > 0.0) pairs += "今开" to String.format(Locale.CHINA, "%.2f", p.open)
    if (p.prevClose > 0.0) pairs += "昨收" to String.format(Locale.CHINA, "%.2f", p.prevClose)
    if (p.high > 0.0) pairs += "最高" to String.format(Locale.CHINA, "%.2f", p.high)
    if (p.low > 0.0) pairs += "最低" to String.format(Locale.CHINA, "%.2f", p.low)
    if (p.turnoverRate > 0.0) pairs += "换手率" to String.format(Locale.CHINA, "%.2f%%", p.turnoverRate)
    if (p.amplitude > 0.0) pairs += "振幅" to String.format(Locale.CHINA, "%.2f%%", p.amplitude)
    if (p.volumeLots > 0L) pairs += "成交量" to String.format(Locale.CHINA, "%.1f 万手", p.volumeLots / VOLUME_WAN)
    if (p.amount > 0.0) pairs += "成交额" to String.format(Locale.CHINA, "%.2f 亿", p.amount / YI)
    if (p.pe != 0.0) pairs += "市盈率" to String.format(Locale.CHINA, "%.1f", p.pe)
    if (p.pb > 0.0) pairs += "市净率" to String.format(Locale.CHINA, "%.2f", p.pb)
    if (p.volumeRatio > 0.0) pairs += "量比" to String.format(Locale.CHINA, "%.2f", p.volumeRatio)
    return pairs
}

/** 北向只有季度口径：报告期必须一起显示，空报告期表示「查过但没有」。 */
private fun northboundText(holding: NorthboundHolding?): String = when {
    holding == null -> "—"
    holding.reportDate.isBlank() -> "未披露"
    else -> String.format(Locale.CHINA, "%.2f%% (%s)", holding.ratio, holding.reportDate)
}

@Composable
private fun InfoCell(label: String, value: String, modifier: Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = StockColors.SubText, fontSize = LABEL_FONT.sp, modifier = Modifier.width(LABEL_WIDTH.dp))
        Text(value, color = StockColors.Text, fontSize = VALUE_FONT.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun SignalLine(data: StockDetailData) {
    val text = if (data.signals.isEmpty()) "无买卖信号：维持观望" else "信号：" + data.signals.joinToString("、") { it.label }
    data.stamp?.let { stamp ->
        Text(
            text = stamp,
            color = StockColors.SubText,
            fontSize = LABEL_FONT.sp,
            modifier = Modifier.padding(horizontal = 12.dp).padding(top = 8.dp),
        )
    }
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = LABEL_FONT.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
    data.filterNote?.let { note ->
        Text(
            text = "条件筛选未通过：$note",
            color = StockColors.Accent,
            fontSize = LABEL_FONT.sp,
            modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp),
        )
    }
}