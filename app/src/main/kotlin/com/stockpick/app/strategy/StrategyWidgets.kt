package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors

internal const val LIMIT_SMALL = 50
internal const val LIMIT_MID = 100
internal const val LIMIT_LARGE = 200
internal val LIMIT_OPTIONS = listOf(LIMIT_SMALL, LIMIT_MID, LIMIT_LARGE)

internal const val CHIP_FONT = 12
internal const val NOTE_FONT = 11
internal const val ROW_FONT = 13
internal const val THIN_DIVIDER = 0.5
internal const val BUTTON_RADIUS = 4

@Composable
internal fun StrategyToolbar(state: StrategyUiState, onRun: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        PoolChips(state)
        RunControls(state, onRun)
        if (state.running) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                color = StockColors.Accent,
            )
        }
    }
}

@Composable
private fun PoolChips(state: StrategyUiState) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.pools, key = { it.id }) { pool ->
            FilterChip(
                selected = pool.id == state.selectedPoolId,
                onClick = { state.selectPool(pool.id) },
                label = { Text(pool.name, fontSize = CHIP_FONT.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = StockColors.AccentSoft,
                    selectedLabelColor = StockColors.Accent,
                ),
            )
        }
    }
}

@Composable
private fun RunControls(state: StrategyUiState, onRun: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text("数量", color = StockColors.SubText, fontSize = CHIP_FONT.sp)
        LIMIT_OPTIONS.forEach { value ->
            FilterChip(
                selected = state.limit == value,
                onClick = { state.selectLimit(value) },
                label = { Text("$value", fontSize = CHIP_FONT.sp) },
                modifier = Modifier.padding(start = 6.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = StockColors.AccentSoft,
                    selectedLabelColor = StockColors.Accent,
                ),
            )
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onRun,
            enabled = !state.running && state.selectedPoolId != null,
            shape = RoundedCornerShape(BUTTON_RADIUS.dp),
        ) {
            Text(if (state.running) "分析中" else "运行策略", fontSize = ROW_FONT.sp)
        }
    }
}

@Composable
internal fun StrategySummary(state: StrategyUiState) {
    val report = state.report ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        SummaryHead(report)
        NoteLine(report.rulesText, StockColors.SubText)
        report.failureSample?.let { NoteLine("失败原因：$it", StockColors.SubText) }
        Text(
            text = if (state.onlyPicked) "只看入选（点击切回全部）" else "全部结果（点击只看入选）",
            color = StockColors.Accent,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier
                .padding(top = 4.dp)
                .clickable { state.toggleOnlyPicked() },
        )
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

@Composable
private fun SummaryHead(report: RunReport) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("入选 ", color = StockColors.SubText, fontSize = CHIP_FONT.sp)
        Text("${report.picked}", color = StockColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(" / ${report.analyzed} 只", color = StockColors.SubText, fontSize = CHIP_FONT.sp)
        Spacer(Modifier.weight(1f))
        Text(
            text = "用时 ${report.elapsedMs / 1000.0}s · 失败 ${report.failed}",
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
        )
    }
}

@Composable
private fun NoteLine(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = NOTE_FONT.sp,
        maxLines = 2,
        modifier = Modifier.padding(top = 2.dp),
    )
}
