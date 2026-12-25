package com.stockpick.app.tail

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.strategy.tail.TailDecision
import com.stockpick.domain.strategy.tail.TailPlan
import com.stockpick.domain.strategy.tail.TailSchedule
import com.stockpick.domain.strategy.tail.TailVerdict
import java.util.Locale

/**
 * 尾盘逐票明细弹窗：当日事实 + 四维得分 + 全部判定理由 + 分批买点与次日离场线。
 *
 * 单独成文件的原因：面板（列表 + 摘要 + 设置）已经够长，弹窗这套「事实/理由/计划」三段
 * 是纯展示、无状态，拆开后两边的函数数量都守在 detekt 的文件级上限内。
 */
@Composable
internal fun TailDecisionDialog(decision: TailDecision, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了", fontSize = FONT_BODY.sp) } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = decision.name,
                    color = StockColors.Text,
                    fontSize = FONT_TITLE.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("  ${decision.code}", color = StockColors.SubText, fontSize = FONT_SMALL.sp)
                Spacer(Modifier.width(6.dp))
                VerdictChip(decision.verdict)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = DIALOG_MAX_H.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) { TailDecisionBody(decision) }
        },
    )
}

@Composable
private fun TailDecisionBody(decision: TailDecision) {
    TailFactsBlock(decision)
    decision.scoreParts.forEach { part ->
        val note = if (part.note.isBlank()) "" else " · ${part.note}"
        Text(
            text = String.format(Locale.CHINA, "%s %.1f 分%s", part.label, part.score, note),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
    }
    if (decision.reasons.isNotEmpty()) TailReasonsBlock(decision.reasons)
    decision.plan?.let { TailPlanBlock(it) }
}

/** 当日事实三行：得分/扫描时间 → 报价与量能 → 均价线占比（取不到分时就说明按缺失处理）。 */
@Composable
private fun TailFactsBlock(decision: TailDecision) {
    val facts = decision.facts
    Text(
        text = String.format(Locale.CHINA, "得分 %.1f · 扫描 %s", decision.score, whenText(decision.scannedAt)),
        color = StockColors.Text,
        fontSize = FONT_SMALL.sp,
        fontWeight = FontWeight.Medium,
    )
    Text(
        text = String.format(
            Locale.CHINA,
            "现价 %.2f（%+.2f%%）· 换手 %.2f%% · 量比 %.2f · 流通市值 %.0f 亿 · 成交额 %.2f 亿",
            facts.last,
            facts.changePct,
            facts.turnoverRate,
            facts.volRatio,
            facts.floatCapYi,
            facts.amountYi,
        ),
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
    )
    Text(
        text = facts.aboveAvgRatio?.let {
            String.format(Locale.CHINA, "均价线上方占比 %.0f%%", it * PERCENT)
        } ?: "均价线占比：未取到分时（按缺失处理，不参与判定）",
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
    )
}

@Composable
private fun TailReasonsBlock(reasons: List<String>) {
    Text("判定理由", color = StockColors.Text, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 3.dp))
    reasons.forEach { Text("· $it", color = StockColors.SubText, fontSize = FONT_SMALL.sp) }
}

/** 买入计划：限价 + 分批时点/仓位/条件，再加次日离场线。 */
@Composable
private fun TailPlanBlock(plan: TailPlan) {
    Text(
        text = String.format(Locale.CHINA, "买入计划（限价 %.2f）", plan.buyLimit),
        color = StockColors.Text,
        fontSize = FONT_SMALL.sp,
        modifier = Modifier.padding(top = 3.dp),
    )
    plan.tranches.forEach {
        Text(
            text = String.format(Locale.CHINA, "· %s 买入 %.0f%% · %s", it.time, it.weightPct, it.condition),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
    }
    Text("次日离场", color = StockColors.Text, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 3.dp))
    plan.sellLines.forEach { Text("· $it", color = StockColors.SubText, fontSize = FONT_SMALL.sp) }
}

/** 结论胶囊：可买（红）/ 观察（黄）/ 淘汰（灰），列表与弹窗共用。 */
@Composable
internal fun VerdictChip(verdict: TailVerdict) {
    val color = when (verdict) {
        TailVerdict.BUY -> StockColors.Up
        TailVerdict.WATCH -> StockColors.Accent
        TailVerdict.DROP -> StockColors.SubText
    }
    Text(
        text = verdict.label,
        color = color,
        fontSize = FONT_SMALL.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .border(0.5.dp, color, RoundedCornerShape(3.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** 毫秒 → 「MM-dd HH:mm」（本地时区），摘要、明细与排程提示共用。 */
internal fun whenText(epochMs: Long): String =
    TailSchedule.localText(epochMs).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))

internal const val DIALOG_MAX_H = 460
private const val PERCENT = 100.0
