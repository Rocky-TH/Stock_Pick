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
import com.stockpick.app.strategy.KlineChart
import com.stockpick.app.strategy.KlinePeriod
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.SignalTag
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
)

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
private const val LABEL_WIDTH = 84
private const val CELL_WEIGHT = 1f
private const val PAIR_SIZE = 2

/**
 * 同花顺式个股详情:大字价格 + 涨跌幅、周期切换、K 线 + 成交量、指标网格。
 * 用人造的整屏弹窗代替 AlertDialog，避免 K 线与指标被挤成一条缝。
 */
@Composable
internal fun StockDetailDialog(data: StockDetailData, onDismiss: () -> Unit) {
    var period by remember(data.code) { mutableStateOf(KlinePeriod.DAY) }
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
                TitleBar(data, onDismiss)
                HorizontalDivider(color = StockColors.Divider, thickness = DIVIDER.dp)
                PriceHeader(data)
                PeriodRow(period) { period = it }
                if (data.bars.isEmpty()) {
                    Text(
                        text = "日线加载中…",
                        color = StockColors.SubText,
                        fontSize = LABEL_FONT.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                } else {
                    KlineChart(data.bars, period, modifier = Modifier.padding(horizontal = 12.dp))
                }
                HorizontalDivider(color = StockColors.Divider, thickness = DIVIDER.dp)
                InfoGrid(data)
                SignalLine(data)
            }
        }
    }
}

@Composable
private fun TitleBar(data: StockDetailData, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(data.name, color = StockColors.Text, fontSize = TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
            Text(data.code, color = StockColors.SubText, fontSize = LABEL_FONT.sp)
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

/** 周期切换：三枚小 chip，选中红字红底。 */
@Composable
private fun PeriodRow(selected: KlinePeriod, onSelect: (KlinePeriod) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KlinePeriod.entries.forEach { period ->
            val active = period == selected
            Text(
                text = period.label,
                color = if (active) StockColors.Accent else StockColors.SubText,
                fontSize = CHIP_FONT.sp,
                modifier = Modifier
                    .background(if (active) StockColors.AccentSoft else Color.Transparent, RoundedCornerShape(3.dp))
                    .clickable { onSelect(period) }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** 指标两列网格：左列常规值，右列结论类信息。 */
@Composable
private fun InfoGrid(data: StockDetailData) {
    val pairs = mutableListOf<Pair<String, String>>()
    data.score?.let { pairs += "综合得分" to String.format(Locale.CHINA, "%.1f", it) }
    data.passed?.let { pairs += "结论" to if (it) "入选" else "观察" }
    pairs += "持仓成本" to (data.costPrice?.let { String.format(Locale.CHINA, "%.2f", it) } ?: "未持仓")
    pairs += "持仓盈亏" to (data.pnlPct?.let { String.format(Locale.CHINA, "%+.2f%%", it) } ?: "—")
    data.metrics?.let { metrics ->
        pairs += "MA5" to String.format(Locale.CHINA, "%.2f", metrics.ma5)
        pairs += "MA20" to String.format(Locale.CHINA, "%.2f", metrics.ma20)
        pairs += "MA60" to String.format(Locale.CHINA, "%.2f", metrics.ma60)
        pairs += "量比" to String.format(Locale.CHINA, "%.2f", metrics.volRatio)
        pairs += "5日动量" to String.format(Locale.CHINA, "%+.2f%%", metrics.momentum5 * PERCENT)
        pairs += "60日位置" to String.format(Locale.CHINA, "%.0f%%", metrics.position * PERCENT)
        if (metrics.amount > 0.0) {
            pairs += "成交额" to String.format(Locale.CHINA, "%.2f 亿", metrics.amount / YI)
        }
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

/** 1 亿 = 1e8 元，成交额按亿展示。 */
private const val YI = 100_000_000.0
