package com.stockpick.app.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.PoolCandidate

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
