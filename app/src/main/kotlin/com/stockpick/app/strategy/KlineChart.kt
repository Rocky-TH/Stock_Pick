// 价格刻度、蜡烛比例与均线配色取自设计稿，逐个提常量反而更难读。
@file:Suppress("MagicNumber")

package com.stockpick.app.strategy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.strategy.model.DailyBar
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private const val CHART_HEIGHT = 200
private const val CHART_FONT = 10
private const val BODY_RATIO = 0.62f
private const val CANDLE_WIDTH = 1.0f
private const val MA_WIDTH = 1.4f
private const val LEGEND_GAP = 8
private const val HEADER_TOP = 6
private const val CHART_TOP = 4
private const val VOLUME_RATIO = 0.22f
private const val VOLUME_GAP = 0.04f
private const val GRID_ALPHA = 0.6f
private const val GRID_LINES = 4
private const val LABEL_SIZE = 18f
private val MA5_COLOR = Color(0xFFF0A020)
private val MA20_COLOR = Color(0xFF3B6FE0)
private val MA60_COLOR = Color(0xFF9B5DE5)

/** K 线周期：日线原始数据按周/月聚合，不额外请求接口。 */
enum class KlinePeriod(val label: String) {
    DAY("日K"),
    WEEK("周K"),
    MONTH("月K"),
}

/**
 * 详情页 K 线：蜡烛 + MA5/20/60 + 底部成交量，涨红跌绿。
 * 传入日线原始序列与周期，内部聚合，UI 只负责选周期。
 */
@Composable
internal fun KlineChart(
    bars: List<DailyBar>,
    period: KlinePeriod = KlinePeriod.DAY,
    modifier: Modifier = Modifier,
) {
    val shown = rememberAggregate(bars, period)
    if (shown.size < MA_LEGEND_MIN) return
    val ma5 = movingAverage(shown, 5)
    val ma20 = movingAverage(shown, 20)
    val ma60 = movingAverage(shown, 60)
    Column(modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(top = HEADER_TOP.dp)) {
            Text(
                text = "近${shown.size}根${period.label}",
                color = StockColors.SubText,
                fontSize = CHART_FONT.sp,
            )
            Spacer(Modifier.weight(1f))
            Legend("MA5", MA5_COLOR)
            Legend("MA20", MA20_COLOR)
            Legend("MA60", MA60_COLOR)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT.dp).padding(top = CHART_TOP.dp)) {
            drawChart(shown, MaValues(ma5, ma20, ma60))
        }
    }
}

@Composable
private fun Legend(text: String, color: Color) {
    Text(text, color = color, fontSize = CHART_FONT.sp)
    Spacer(Modifier.width(LEGEND_GAP.dp))
}

/** 三条均线的取值序列，打包后只占一个参数位。 */
private class MaValues(
    val ma5: List<Double?>,
    val ma20: List<Double?>,
    val ma60: List<Double?>,
)

/** 蜡烛：阳线红、阴线绿；先画影线再画实体，均线叠在上面，底部画成交量。 */
private fun DrawScope.drawChart(bars: List<DailyBar>, ma: MaValues) {
    val high = bars.maxOf { it.high }
    val low = bars.minOf { it.low }
    val span = (high - low).takeIf { it > 0.0 } ?: 1.0
    val priceHeight = size.height * (1f - VOLUME_RATIO - VOLUME_GAP)
    val volumeTop = priceHeight + size.height * VOLUME_GAP
    val step = size.width / bars.size
    val body = step * BODY_RATIO
    fun yOf(value: Double): Float = (priceHeight * ((high - value) / span)).toFloat()

    drawGrid(high, low, priceHeight)
    val maxVolume = bars.maxOf { it.volume }.takeIf { it > 0L } ?: 1L
    bars.forEachIndexed { index, bar ->
        val x = step * index + step / 2
        val color = if (bar.close >= bar.open) StockColors.Up else StockColors.Down
        drawLine(color, Offset(x, yOf(bar.high)), Offset(x, yOf(bar.low)), strokeWidth = CANDLE_WIDTH)
        val top = yOf(maxOf(bar.open, bar.close))
        val bottom = yOf(minOf(bar.open, bar.close))
        drawRect(
            color,
            topLeft = Offset(x - body / 2, top),
            size = Size(body, (bottom - top).coerceAtLeast(CANDLE_WIDTH)),
        )
        val volumeHeight = size.height * VOLUME_RATIO * (bar.volume.toFloat() / maxVolume)
        drawRect(
            color.copy(alpha = VOLUME_ALPHA),
            topLeft = Offset(x - body / 2, volumeTop + size.height * VOLUME_RATIO - volumeHeight),
            size = Size(body, volumeHeight),
        )
    }
    drawAverage(ma.ma5, step, ::yOf, MA5_COLOR)
    drawAverage(ma.ma20, step, ::yOf, MA20_COLOR)
    drawAverage(ma.ma60, step, ::yOf, MA60_COLOR)
}

/** 三条横向参考线 + 右侧价格刻度，便于快速估价位。 */
private fun DrawScope.drawGrid(high: Double, low: Double, priceHeight: Float) {
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.GRAY
        textSize = LABEL_SIZE
        isAntiAlias = true
        alpha = (GRID_ALPHA * 255).toInt()
    }
    repeat(GRID_LINES) { index ->
        val ratio = index.toFloat() / (GRID_LINES - 1)
        val y = priceHeight * ratio
        drawLine(
            StockColors.Divider,
            Offset(0f, y),
            Offset(size.width, y),
            strokeWidth = 0.5f,
        )
        val value = high - (high - low) * ratio
        drawContext.canvas.nativeCanvas.drawText(
            String.format(Locale.CHINA, "%.2f", value),
            size.width - LABEL_SIZE * 3,
            (y + LABEL_SIZE).coerceAtMost(priceHeight),
            paint,
        )
    }
}

@Suppress("LongParameterList")
private fun DrawScope.drawAverage(
    values: List<Double?>,
    step: Float,
    yOf: (Double) -> Float,
    color: Color,
) {
    val path = Path()
    var started = false
    values.forEachIndexed { index, value ->
        if (value == null) return@forEachIndexed
        val point = Offset(step * index + step / 2, yOf(value))
        if (started) path.lineTo(point.x, point.y) else path.moveTo(point.x, point.y)
        started = true
    }
    if (started) drawPath(path, color, style = Stroke(width = MA_WIDTH))
}

/** 按周期聚合：周线取周一为键，月线取年月；开盘取首根、收盘取末根、量额相加。 */
internal fun aggregate(bars: List<DailyBar>, period: KlinePeriod): List<DailyBar> {
    if (period == KlinePeriod.DAY) return bars
    return bars.groupBy { periodKey(it.date, period) }.values.map { group ->
        DailyBar(
            date = group.last().date,
            open = group.first().open,
            close = group.last().close,
            high = group.maxOf { it.high },
            low = group.minOf { it.low },
            volume = group.sumOf { it.volume },
            amount = group.sumOf { it.amount },
        )
    }
}

private fun periodKey(date: LocalDate, period: KlinePeriod): String = when (period) {
    KlinePeriod.DAY -> date.toString()
    KlinePeriod.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
    KlinePeriod.MONTH -> "${date.year}-${date.monthValue}"
}

/** 周期切换时重算聚合结果，避免每帧重复分组。 */
@Composable
private fun rememberAggregate(bars: List<DailyBar>, period: KlinePeriod): List<DailyBar> {
    val holder = androidx.compose.runtime.remember(bars, period) { aggregate(bars, period) }
    return holder
}

private fun movingAverage(bars: List<DailyBar>, window: Int): List<Double?> =
    bars.indices.map { index ->
        if (index < window - 1) {
            null
        } else {
            bars.subList(index - window + 1, index + 1).sumOf { it.close } / window
        }
    }

private const val MA_LEGEND_MIN = 5
private const val VOLUME_ALPHA = 0.55f
