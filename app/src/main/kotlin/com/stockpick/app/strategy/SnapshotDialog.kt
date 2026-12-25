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
import com.stockpick.app.ui.HintLine
import com.stockpick.app.ui.groupHints
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import java.util.Locale

private const val TITLE_FONT = 15
private const val BODY_FONT = 12
private const val SUB_FONT = 11
private const val SUB_LINE = 14
private const val LABEL_WEIGHT = 0.4f

/** 百分比换算与「亿元」单位：格式化模板里出现这两个数会被 detekt 当魔法数。 */
private const val PERCENT = 100.0
private const val YI = 100_000_000.0

/**
 * 上次运行的明细：得分结论 + 关键指标 + 逐条判定，全部来自落盘的 [SymbolSnapshot]。
 *
 * 用户从行情页/选股页点开同一只票看到的是同一份快照；
 * 想看最新行情下的评分构成与 K 线，就在选股页重新点「运行」走 [StrategyDetailDialog]。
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

/** 正文：时间与归属 → 得分结论 → 报价/持仓 → 关键指标 → 信号与逐条判定。 */
@Composable
private fun SnapshotBody(snap: SymbolSnapshot) {
    Line("运行时间", "${snap.timeText} · ${snap.poolName.ifBlank { "—" }}")
    Line("得分", String.format(Locale.CHINA, "%.0f", snap.score) + if (snap.passed) " · 入选" else " · 未入选")
    Line("当时报价", money(snap.last) + "  " + pctText(snap.changePct), priceColor(snap.changePct))
    snap.pnlPct?.let { Line("持仓", "成本 ${money(snap.costPrice ?: 0.0)} · ${pctText(it)}", priceColor(it)) }
    snap.metrics?.let { metrics ->
        SectionTitle("关键指标")
        Line(
            "均线",
            String.format(Locale.CHINA, "MA5 %.2f / MA20 %.2f / MA60 %.2f", metrics.ma5, metrics.ma20, metrics.ma60),
        )
        Line("量能", String.format(Locale.CHINA, "量比 %.2f · 20日均量 %.0f手", metrics.volRatio, metrics.avgVolume20))
        Line("动量", String.format(Locale.CHINA, "5日 %+.1f%% · 20日趋势 %.1f", metrics.momentum5, metrics.trend))
        Line(
            "位置",
            String.format(Locale.CHINA, "收盘位置 %.0f%% · 距前高 %.2f%%", metrics.closePos * PERCENT, metrics.drawdownPct),
        )
        Line("成交额", String.format(Locale.CHINA, "%.2f 亿", metrics.amount / YI))
    }
    if (snap.signals.isNotEmpty()) Line("命中信号", snap.signals.joinToString("·"))
    snap.filterNote?.takeIf { it.isNotBlank() }?.let { Line("筛选说明", it) }
    if (snap.hints.isNotEmpty()) HintList(snap.hints)
    Text(
        text = "以上为上次运行落盘的明细；点「运行」可刷新到最新行情与 K 线",
        color = StockColors.SubText,
        fontSize = SUB_FONT.sp,
        lineHeight = SUB_LINE.sp,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = StockColors.SubText,
        fontSize = SUB_FONT.sp,
        lineHeight = SUB_LINE.sp,
        modifier = Modifier.padding(top = 6.dp),
    )
}

/**
 * 逐条判定：**按类别分组**，组标题写该类启用几条、采用哪条，组内逐条给关键结论。
 *
 * 与个股面板用同一套 [groupHints]，落盘快照与实时结果看到的层级一致。
 */
@Composable
private fun HintList(hints: List<SnapshotHint>) {
    SectionTitle("生效策略逐条判定（命中 ${hints.count { it.hit }} / 共 ${hints.size}）")
    val groups = groupHints(hints.map { it.kind to HintLine(it.name, it.verdict, it.hit, it.detail) })
    groups.forEach { group ->
        Text(
            text = group.title,
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            lineHeight = SUB_LINE.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp),
        )
        group.lines.forEach { line ->
            Text(
                text = "${if (line.hit) "✔" else "✘"} ${line.name}" +
                    if (line.verdict.isBlank()) "" else "：${line.verdict}",
                color = if (line.hit) StockColors.Text else StockColors.SubText,
                fontSize = SUB_FONT.sp,
                lineHeight = SUB_LINE.sp,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

@Composable
private fun Line(label: String, value: String, color: Color = StockColors.Text) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            label,
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            lineHeight = SUB_LINE.sp,
            modifier = Modifier.weight(LABEL_WEIGHT),
        )
        Text(
            text = value,
            color = color,
            fontSize = SUB_FONT.sp,
            lineHeight = SUB_LINE.sp,
            modifier = Modifier.weight(1f),
        )
    }
}
