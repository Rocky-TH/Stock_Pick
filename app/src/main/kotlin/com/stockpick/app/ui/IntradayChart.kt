package com.stockpick.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.domain.market.model.IntradaySeries
import java.util.Locale

private val CHART_HEIGHT = 170.dp
private val VOLUME_HEIGHT = 42.dp
private const val CAPTION_FONT = 11
private const val DASH = 6f
private const val GAP = 4f
private const val STROKE_WIDTH = 1.6f
private const val AVG_STROKE = 1.1f
private const val VOLUME_ALPHA = 0.55f
private const val HALF = 0.5f
private const val YI = 100_000_000.0
private const val WAN = 10_000.0

/**
 * 分时图：现价线 + 均价线 + 昨收虚线，底部叠当日分时量柱。
 *
 * 纵轴按「当日价格与均价、昨收」的取值范围展开；涨跌配色沿用列表的红涨绿跌。
 */
@Composable
internal fun IntradayChart(series: IntradaySeries, modifier: Modifier = Modifier) {
    val range = SeriesRange.of(series)
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            if (!range.isDrawable || series.points.isEmpty()) return@Canvas
            val painter = IntradayPainter(series, Geometry(size.width, size.height, VOLUME_HEIGHT.toPx(), range))
            with(painter) {
                drawPrevClose()
                drawVolume(range.maxVolume)
                drawTrend(series.points.map { it.price }, painter.priceTone, STROKE_WIDTH)
                drawTrend(series.points.map { it.avgPrice }, StockColors.SubText, AVG_STROKE)
            }
        }
        Caption(series)
    }
}

/** 一次计算出的坐标范围：上下界 + 最大量，避免每帧重复扫列表。 */
private class SeriesRange(val top: Double, val bottom: Double, val maxVolume: Long) {
    val isDrawable: Boolean get() = top > bottom && top > 0.0

    companion object {
        val EMPTY = SeriesRange(0.0, 0.0, 1L)

        fun of(series: IntradaySeries): SeriesRange {
            val candidates = series.points.map { it.price } +
                series.points.map { it.avgPrice } +
                listOf(series.prevClose).filter { it > 0.0 }
            if (candidates.isEmpty()) return EMPTY
            val maxVolume = series.points.maxOfOrNull { it.volumeLots }?.coerceAtLeast(1L) ?: 1L
            return SeriesRange(candidates.max(), candidates.min(), maxVolume)
        }
    }
}

/** 像素坐标换算：价格区在上，量柱区占底部固定高度。 */
private class Geometry(
    private val width: Float,
    height: Float,
    private val volumePx: Float,
    private val range: SeriesRange,
) {
    private val priceHeight = height - volumePx
    private val span = range.top - range.bottom
    val fullHeight = height

    fun y(price: Double): Float = (priceHeight * (range.top - price) / span).toFloat()

    fun x(index: Int, count: Int): Float = if (count <= 1) 0f else width * index / (count - 1)

    fun barHeight(volume: Long, maxVolume: Long): Float =
        (volumePx * volume.toDouble() / maxVolume).toFloat()

    fun barWidth(count: Int): Float = (width / count).coerceAtLeast(1f)
}

/** 把「画什么」和「怎么换算像素」分开：三条曲线共用同一套坐标，配色只在此处决定。 */
private class IntradayPainter(private val series: IntradaySeries, private val geo: Geometry) {
    val priceTone: Color = priceColor(series.changePct)

    /** 昨收基准线：虚线，不作涨跌判断依据。 */
    fun DrawScope.drawPrevClose() {
        val prevClose = series.prevClose
        if (prevClose <= 0.0) return
        val y = geo.y(prevClose)
        var x = 0f
        while (x < size.width) {
            drawLine(
                color = StockColors.SubText.copy(alpha = HALF),
                start = Offset(x, y),
                end = Offset((x + DASH).coerceAtMost(size.width), y),
                strokeWidth = 1f,
            )
            x += DASH + GAP
        }
    }

    /** 量柱先画，价格线压在上面；宽度按点数均分。 */
    fun DrawScope.drawVolume(maxVolume: Long) {
        val count = series.points.size
        val barWidth = geo.barWidth(count)
        series.points.forEachIndexed { index, point ->
            val height = geo.barHeight(point.volumeLots, maxVolume)
            drawRect(
                color = priceTone.copy(alpha = VOLUME_ALPHA),
                topLeft = Offset(geo.x(index, count), geo.fullHeight - height),
                size = Size(barWidth, height),
            )
        }
    }

    /** 一条价格折线（现价或均价）。 */
    fun DrawScope.drawTrend(values: List<Double>, tone: Color, width: Float) {
        if (values.isEmpty()) return
        val path = Path().apply {
            values.forEachIndexed { index, value ->
                val x = geo.x(index, values.size)
                val y = geo.y(value)
                if (index == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(path, color = tone, style = Stroke(width = width.dp.toPx()))
    }
}

@Composable
private fun Caption(series: IntradaySeries) {
    Text(
        text = String.format(
            Locale.CHINA,
            "%s · 现价 %.2f · 均价 %.2f · 量 %.1f 万手 · 额 %.2f 亿",
            series.tradeDate,
            series.lastPrice,
            series.points.lastOrNull()?.avgPrice ?: 0.0,
            series.totalVolumeLots / WAN,
            series.totalAmount / YI,
        ),
        modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
        color = StockColors.SubText,
        fontSize = CAPTION_FONT.sp,
        fontFamily = FontFamily.Monospace,
    )
}