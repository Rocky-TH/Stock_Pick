package com.stockpick.app.strategy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.domain.strategy.model.StrategyResult
import java.util.Locale

private const val PERCENT = 100.0
private const val LABEL_WIDTH = 120
private const val DIALOG_TITLE_FONT = 16
private const val LABEL_FONT = 12
private const val VALUE_FONT = 12
private const val LINE_PADDING = 3
private const val DIVIDER_TOP = 8
private const val SIGNAL_TOP = 6

@Composable
internal fun StrategyDetailDialog(result: StrategyResult, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        title = { Text("${result.name}  ${result.code}", fontSize = DIALOG_TITLE_FONT.sp) },
        text = {
            Column {
                if (result.bars.isNotEmpty()) {
                    KlineChart(result.bars)
                    HorizontalDivider(
                        color = StockColors.Divider,
                        thickness = THIN_DIVIDER.dp,
                        modifier = Modifier.padding(top = DIVIDER_TOP.dp),
                    )
                }
                DetailLines(result)
                Text(
                    text = signalText(result),
                    color = StockColors.SubText,
                    fontSize = NOTE_FONT.sp,
                    modifier = Modifier.padding(top = SIGNAL_TOP.dp),
                )
            }
        },
    )
}

@Composable
private fun DetailLines(result: StrategyResult) {
    val metrics = result.metrics
    DetailLine("最新价", money(result.last), priceColor(result.changePct))
    DetailLine("涨跌", pctText(result.changePct), priceColor(result.changePct))
    DetailLine("综合得分", String.format(Locale.CHINA, "%.1f", result.score), StockColors.Text)
    DetailLine("MA5 / MA20 / MA60", maText(metrics.ma5, metrics.ma20, metrics.ma60), StockColors.SubText)
    DetailLine("5日动量", ratioText(metrics.momentum5), priceColor(metrics.momentum5))
    DetailLine("量比", String.format(Locale.CHINA, "%.2f", metrics.volRatio), StockColors.SubText)
    DetailLine("60日位置", String.format(Locale.CHINA, "%.0f%%", metrics.position * PERCENT), StockColors.SubText)
    DetailLine("结论", if (result.passed) "入选" else "观察", verdictColor(result.passed))
}

@Composable
private fun DetailLine(label: String, value: String, color: Color) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = LINE_PADDING.dp)) {
        Text(label, color = StockColors.SubText, fontSize = LABEL_FONT.sp, modifier = Modifier.width(LABEL_WIDTH.dp))
        Text(value, color = color, fontSize = VALUE_FONT.sp, fontFamily = FontFamily.Monospace)
    }
}

private fun signalText(result: StrategyResult): String =
    if (result.signals.isEmpty()) "无买卖信号：维持观望"
    else "信号：" + result.signals.joinToString("、") { it.label }

private fun verdictColor(passed: Boolean): Color = if (passed) StockColors.Accent else StockColors.SubText
