package com.stockpick.app.strategy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import java.util.Locale

private const val TITLE_FONT = 15
private const val BODY_FONT = 12
private const val SUB_FONT = 11
private const val LABEL_WEIGHT = 0.4f

/**
 * 上次运行的轻量明细：只有快照（得分/信号/命中提示），没有评分构成与 K 线。
 *
 * 页面默认就回显上次结果，点进来能确认"这条结论是什么时候、在哪个池、什么依据下得出的"；
 * 想看指标构成就在选股页重新跑一次，走完整的 [StrategyDetailDialog]。
 */
@Composable
internal fun SnapshotDetailDialog(snap: SymbolSnapshot, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了", fontSize = BODY_FONT.sp) }
        },
        title = { SnapTitle(snap) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                SnapshotBody(snap)
            }
        },
    )
}

@Composable
private fun SnapTitle(snap: SymbolSnapshot) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = snap.name.ifBlank { snap.code },
            color = StockColors.Text,
            fontSize = TITLE_FONT.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(text = "  ${snap.code}", color = StockColors.SubText, fontSize = SUB_FONT.sp)
    }
}

/** 正文：时间与归属 → 得分结论 → 报价/持仓 → 信号与命中提示。 */
@Composable
private fun SnapshotBody(snap: SymbolSnapshot) {
    Line("运行时间", "${snap.timeText} · ${snap.poolName.ifBlank { "—" }}")
    Line("得分", String.format(Locale.CHINA, "%.0f", snap.score) + if (snap.passed) " · 入选" else " · 未入选")
    Line("当时报价", money(snap.last) + "  " + pctText(snap.changePct), priceColor(snap.changePct))
    snap.pnlPct?.let { Line("持仓", "成本 ${money(snap.costPrice ?: 0.0)} · ${pctText(it)}", priceColor(it)) }
    if (snap.signals.isNotEmpty()) Line("命中信号", snap.signals.joinToString("·"))
    snap.filterNote?.takeIf { it.isNotBlank() }?.let { Line("筛选说明", it) }
    if (snap.hints.isNotEmpty()) HintList(snap.hints)
    Text(
        text = "这是上次运行保存的摘要；重新点「运行」可看完整评分构成与 K 线",
        color = StockColors.SubText,
        fontSize = SUB_FONT.sp,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun HintList(hints: List<String>) {
    Text(
        text = "命中提示",
        color = StockColors.SubText,
        fontSize = SUB_FONT.sp,
        modifier = Modifier.padding(top = 6.dp),
    )
    hints.forEach { Text("· $it", color = StockColors.Text, fontSize = SUB_FONT.sp) }
}

@Composable
private fun Line(label: String, value: String, color: Color = StockColors.Text) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(label, color = StockColors.SubText, fontSize = SUB_FONT.sp, modifier = Modifier.weight(LABEL_WEIGHT))
        Text(text = value, color = color, fontSize = SUB_FONT.sp, modifier = Modifier.weight(1f))
    }
}
