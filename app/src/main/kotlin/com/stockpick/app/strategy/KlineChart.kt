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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.strategy.model.DailyBar
import java.util.Locale

private const val CHART_HEIGHT = 150
private const val CHART_FONT = 10
private const val MA5_WINDOW = 5
private const val MA20_WINDOW = 20
private const val BODY_RATIO = 0.62f
private const val CANDLE_WIDTH = 1.0f
private const val MA_WIDTH = 1.4f
private const val LEGEND_GAP = 8
private const val HEADER_TOP = 6
private const val CHART_TOP = 4
private val MA5_COLOR = Color(0xFFF0A020)
private val MA20_COLOR = Color(0xFF3B6FE0)

/** 详情弹窗里的日 K 线：蜡烛 + MA5/MA20，配色沿用涨红跌绿。 */
@Composable
internal fun KlineChart(bars: List<DailyBar>, modifier: Modifier = Modifier) {
    if (bars.size < MA5_WINDOW) return
    val ma5 = movingAverage(bars, MA5_WINDOW)
    val ma20 = movingAverage(bars, MA20_WINDOW)
    Column(modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(top = HEADER_TOP.dp)) {
            Text("近${bars.size}日K线", color = StockColors.SubText, fontSize = CHART_FONT.sp)
            Spacer(Modifier.weight(1f))
            Text("MA5", color = MA5_COLOR, fontSize = CHART_FONT.sp)
            Spacer(Modifier.width(LEGEND_GAP.dp))
            Text("MA20", color = MA20_COLOR, fontSize = CHART_FONT.sp)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT.dp).padding(top = CHART_TOP.dp)) {
            drawCandles(bars, ma5, ma20)
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = String.format(Locale.CHINA, "最低 %.2f", bars.minOf { it.low }),
                color = StockColors.SubText,
                fontSize = CHART_FONT.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = String.format(Locale.CHINA, "最高 %.2f", bars.maxOf { it.high }),
                color = StockColors.SubText,
                fontSize = CHART_FONT.sp,
            )
        }
    }
}

/** 蜡烛：阳线红、阴线绿；先画影线再画实体，均线叠在上面。 */
private fun DrawScope.drawCandles(bars: List<DailyBar>, ma5: List<Double?>, ma20: List<Double?>) {
    val high = bars.maxOf { it.high }
    val low = bars.minOf { it.low }
    val span = (high - low).takeIf { it > 0.0 } ?: 1.0
    val step = size.width / bars.size
    val body = step * BODY_RATIO
    fun yOf(value: Double): Float = (size.height * ((high - value) / span)).toFloat()

    bars.forEachIndexed { index, bar ->
        val x = step * index + step / 2
        val color = if (bar.close >= bar.open) StockColors.Up else StockColors.Down
        drawLine(color, Offset(x, yOf(bar.high)), Offset(x, yOf(bar.low)), strokeWidth = CANDLE_WIDTH)
        val top = yOf(maxOf(bar.open, bar.close))
        val bottom = yOf(minOf(bar.open, bar.close))
        val bodyHeight = (bottom - top).coerceAtLeast(CANDLE_WIDTH)
        drawRect(color, topLeft = Offset(x - body / 2, top), size = Size(body, bodyHeight))
    }
    drawAverage(ma5, step, ::yOf, MA5_COLOR)
    drawAverage(ma20, step, ::yOf, MA20_COLOR)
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

private fun movingAverage(bars: List<DailyBar>, window: Int): List<Double?> =
    bars.indices.map { index ->
        if (index < window - 1) {
            null
        } else {
            bars.subList(index - window + 1, index + 1).sumOf { it.close } / window
        }
    }
