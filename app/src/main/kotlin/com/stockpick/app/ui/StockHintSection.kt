package com.stockpick.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.strategy.model.StrategyHint

private const val HINT_FONT = 12
private const val GROUP_FONT = 11
private const val HINT_DETAIL_FONT = 10
private const val HINT_LINE_HEIGHT = 13

/** 未命中的理由用淡红字，避免和「已触发信号」的红字抢注意力。 */
private const val HINT_DIM = 0.75f

/**
 * 按生效策略逐条判定：**先按类别分组**，组内每条策略各给一行结论 + 一行理由。
 *
 * 分组解决的是「同类开两条只有一条生效」的困惑：组标题写明该类启用几条、引擎实际采用哪条，
 * 组内逐条给满足情况（选股/筛选/买入/卖出）或分数（打分），不再平铺成一长串看不出归属的行。
 */
@Composable
internal fun HintSection(data: StockDetailData) {
    if (data.hints.isEmpty()) return
    val groups = groupHints(data.hints.map { it.kind to it.toLine() })
    Column(
        modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = "生效策略逐条判定（${data.hints.size} 条 · 命中 ${data.hints.count { it.hit }} 条）",
            color = StockColors.Text,
            fontSize = HINT_FONT.sp,
            fontWeight = FontWeight.Medium,
        )
        groups.forEach { group -> HintGroupBlock(group) }
    }
}

@Composable
private fun HintGroupBlock(group: HintGroup) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = group.title,
            color = StockColors.SubText,
            fontSize = GROUP_FONT.sp,
            fontWeight = FontWeight.SemiBold,
        )
        group.lines.forEach { line -> HintRow(line) }
    }
}

/** 一条策略：`✔ 名称` 左、结论右；明细另起一行，未命中用淡红字。 */
@Composable
private fun HintRow(line: HintLine) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${if (line.hit) "✔" else "✘"} ${line.name}",
                color = if (line.hit) StockColors.Text else StockColors.SubText,
                fontSize = HINT_DETAIL_FONT.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = line.verdict,
                color = if (line.hit) StockColors.Accent else StockColors.SubText,
                fontSize = HINT_DETAIL_FONT.sp,
                fontWeight = if (line.hit) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
        line.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            Text(
                text = detail,
                color = if (line.hit) StockColors.SubText else StockColors.Accent.copy(alpha = HINT_DIM),
                fontSize = HINT_DETAIL_FONT.sp,
                lineHeight = HINT_LINE_HEIGHT.sp,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

/** 实时结果 → 界面行：两种来源（实时/落盘）在分组前先对齐字段。 */
internal fun StrategyHint.toLine(): HintLine =
    HintLine(name = name, verdict = verdict, hit = hit, detail = detail)
