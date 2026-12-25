package com.stockpick.app.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.PoolCandidate
import com.stockpick.domain.manage.model.PoolFilterEngine

private const val CAND_ROW_FONT = 12
private const val CAND_NOTE_FONT = 11
private const val CAND_ROW_HEIGHT = 52
private const val CAND_NAME_WEIGHT = 1.4f
private const val CAND_PRICE_WEIGHT = 0.6f
private const val CAND_CAP_WEIGHT = 0.8f
private const val CAND_INDUSTRY_WEIGHT = 0.9f
private const val CAND_PAD_END = 4

/** 候选行：勾选框 + 名称/代码 + 现价 + 市值 + 行业，一行放完不折行。 */
@Composable
internal fun CandidateRow(candidate: PoolCandidate, checked: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(CAND_ROW_HEIGHT.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        CandidateTitle(candidate, Modifier.weight(CAND_NAME_WEIGHT))
        CandidateNum(candidate.price?.let { String.format("%.2f", it) } ?: "—", CAND_PRICE_WEIGHT)
        CandidateNum(capText(candidate.marketCapYi), CAND_CAP_WEIGHT)
        Text(
            text = candidate.industry.ifBlank { "—" },
            fontSize = CAND_NOTE_FONT.sp,
            color = StockColors.SubText,
            modifier = Modifier.weight(CAND_INDUSTRY_WEIGHT),
            maxLines = 1,
        )
    }
}

/** 名称 + 「代码 · 在线标记」两行叠放，权重列由父行给定宽度。 */
@Composable
private fun CandidateTitle(candidate: PoolCandidate, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(
            text = candidate.name.ifBlank { candidate.symbol },
            fontSize = CAND_ROW_FONT.sp,
            maxLines = 1,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                candidate.symbol,
                fontSize = CAND_NOTE_FONT.sp,
                color = StockColors.SubText,
                fontFamily = FontFamily.Monospace,
            )
            if (candidate.remote) {
                Text(text = " 在线", fontSize = CAND_NOTE_FONT.sp, color = StockColors.Accent)
            }
        }
    }
}

@Composable
private fun RowScope.CandidateNum(text: String, weight: Float) {
    Text(
        text = text,
        fontSize = CAND_ROW_FONT.sp,
        modifier = Modifier.weight(weight).padding(end = CAND_PAD_END.dp),
        maxLines = 1,
    )
}

/** 状态行：命中/已选/截断说明 + 「刷新清单」出口。 */
@Composable
internal fun StatusLine(state: PoolAddState, onRefresh: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = statusText(state),
                fontSize = CAND_NOTE_FONT.sp,
                color = StockColors.SubText,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRefresh) { Text("刷新清单", fontSize = CAND_NOTE_FONT.sp) }
        }
        state.onlineNote?.let {
            Text(it, fontSize = CAND_NOTE_FONT.sp, color = StockColors.Accent)
        }
    }
}

private fun statusText(state: PoolAddState): String = when {
    state.loading && state.total > 0 -> "正在补抓库里缺失的档案 ${state.done}/${state.total}"
    state.loading -> "正在查本地数据库…（库为空才联网拉清单）"
    state.onlineBusy -> "本地清单没有命中，正在联网检索…"
    else -> buildString {
        append("命中 ${state.matchCount} 只 · 已选 ${state.selected.size} 只")
        if (state.capped) append(" · 列表最多列 ${PoolFilterEngine.MAX_RESULT} 只，可用关键词/条件缩小")
        state.note?.let { append(" · $it") }
    }
}

/**
 * 搜不到时的解释与出口：是关键词没命中（联网也没查到）、还是被价格/市值/行业条件筛掉了。
 * 给出「只按名称找」出口，而不是一句"没有符合条件的股票"就结束。
 */
@Composable
internal fun NoResultHint(state: PoolAddState) {
    Column(modifier = Modifier.padding(8.dp)) {
        Text(
            text = if (state.onlineBusy) {
                "本地清单没有，正在联网检索…"
            } else if (state.keyword.isNotBlank()) {
                "没找到「${state.keyword.trim()}」：可能是本地清单里缺这只票，或价格/市值/行业条件把它筛掉了。"
            } else {
                "当前条件下没有股票：试着放宽价格/市值区间，或换个行业关键词。"
            },
            fontSize = CAND_NOTE_FONT.sp,
            color = StockColors.SubText,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (state.keyword.isNotBlank() && state.filter.hasCondition) {
                TextButton(onClick = state::clearConditions) {
                    Text("只按名称找", fontSize = CAND_NOTE_FONT.sp)
                }
            }
        }
    }
}
