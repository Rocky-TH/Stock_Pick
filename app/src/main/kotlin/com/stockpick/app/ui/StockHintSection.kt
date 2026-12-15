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
private const val HINT_DETAIL_FONT = 10
private const val HINT_LINE_HEIGHT = 14

/** 未命中的理由用淡红字，避免和「已触发信号」的红字抢注意力。 */
private const val HINT_DIM = 0.75f

/**
 * 按生效策略逐条提示：每条策略一行结论 + 一行理由/口径。
 *
 * 合并结论（信号行）只说明「这只票怎么样」，这里回答「是哪条策略、为什么」——
 * 用户同时开了两条卖出策略时，能分别看到各自是否触发，而不是只看到合并后的一条。
 * 单独成文件是为了让个股面板保持在可读长度内。
 */
@Composable
internal fun HintSection(data: StockDetailData) {
    if (data.hints.isEmpty()) return
    Column(
        modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "生效策略并行提示（${data.hints.size} 条 · 命中 ${data.hints.count { it.hit }} 条）",
            color = StockColors.Text,
            fontSize = HINT_FONT.sp,
            fontWeight = FontWeight.Medium,
        )
        data.hints.forEach { hint -> HintRow(hint) }
    }
}

@Composable
private fun HintRow(hint: StrategyHint) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${hint.kind.label} · ${hint.name}",
                color = StockColors.SubText,
                fontSize = HINT_DETAIL_FONT.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = hint.verdict,
                color = if (hint.hit) StockColors.Accent else StockColors.SubText,
                fontSize = HINT_DETAIL_FONT.sp,
                fontWeight = if (hint.hit) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
        hint.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            Text(
                text = detail,
                color = if (hint.hit) StockColors.SubText else StockColors.Accent.copy(alpha = HINT_DIM),
                fontSize = HINT_DETAIL_FONT.sp,
                lineHeight = HINT_LINE_HEIGHT.sp,
            )
        }
    }
}