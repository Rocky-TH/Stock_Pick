package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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

/** 数量档位；[FULL_POOL] 表示跑整池（全 A 约 5565 只）。 */
internal val LIMIT_OPTIONS = listOf(LIMIT_SMALL, LIMIT_MID, LIMIT_LARGE, FULL_POOL)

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
                progress = { state.ratio },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                color = StockColors.Accent,
                trackColor = StockColors.Divider,
            )
        }
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

@Composable
private fun PoolChips(state: StrategyUiState) {
    if (state.pools.isEmpty()) {
        Text(
            "还没有股票池：先到「我的 → 股票池」新建，并用「搜索添加」按价格/市值/行业挑股。",
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.pools, key = { it.id }) { pool ->
            FilterChip(
                selected = pool.id == state.selectedPoolId,
                onClick = { state.selectPool(pool.id) },
                label = { Text(pool.name, fontSize = CHIP_FONT.sp) },
                colors = chipColors(),
            )
        }
    }
}

@Composable
internal fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = StockColors.AccentSoft,
    selectedLabelColor = StockColors.Accent,
)

@Composable
private fun RunControls(state: StrategyUiState, onRun: () -> Unit) {
    Column(modifier = Modifier.padding(top = 4.dp)) {
        // 第一行只放数量档位：文案变长时可横向滚动，不会挤掉第二行的按钮
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item { Text("数量", color = StockColors.SubText, fontSize = CHIP_FONT.sp) }
            items(LIMIT_OPTIONS) { value ->
                FilterChip(
                    selected = state.limit == value,
                    onClick = { state.selectLimit(value) },
                    label = { Text(if (value == FULL_POOL) "全池" else "$value", fontSize = CHIP_FONT.sp) },
                    colors = chipColors(),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            FilterChip(
                selected = state.offline,
                onClick = { state.toggleOffline() },
                label = { Text("仅缓存", fontSize = CHIP_FONT.sp) },
                colors = chipColors(),
            )
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onRun,
                enabled = !state.running && state.selectedPoolId != null,
                shape = RoundedCornerShape(BUTTON_RADIUS.dp),
                colors = ButtonDefaults.buttonColors(containerColor = StockColors.Accent),
                modifier = Modifier.padding(start = 6.dp),
            ) {
                Text(if (state.running) "分析中" else "运行策略", fontSize = ROW_FONT.sp)
            }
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
        Text(
            text = buildString {
                append(report.poolName.ifBlank { "股票池" })
                append(if (report.fullPool) "·全池" else "·前${report.analyzed}只")
                append("  ·  持仓 ${report.heldCount} 只参与真实成本判定")
            },
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
        NoteLine(report.rulesText, StockColors.SubText)
        CacheLine(report)
        DiffLine(state.diff)
        report.failureBreakdown?.let { NoteLine("失败分布：$it", StockColors.SubText) }
        report.failureSample?.let { NoteLine("失败原因：$it", StockColors.SubText) }
        ToggleRow(state)
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

/** 缓存口径一行：告诉用户这次是从本地盘读的还是去外面补抓的。 */
@Composable
private fun CacheLine(report: RunReport) {
    val mode = if (report.offline) "仅缓存" else "自动补抓"
    val text = buildString {
        append("数据 $mode：缓存命中 ${report.cacheHits} 只")
        if (!report.offline) append(" · 补抓 ${report.fetched} 只")
        if (report.filtered > 0) append(" · 条件淘汰 ${report.filtered} 只")
    }
    Text(text = text, color = StockColors.SubText, fontSize = NOTE_FONT.sp, modifier = Modifier.padding(top = 2.dp))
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

/** 与上次运行对比：只报数量与方向，点开详情仍可逐只看。 */
@Composable
private fun DiffLine(diff: RunDiff?) {
    val text = when {
        diff == null -> "首次运行，暂无历史对比"
        !diff.changed -> "与上次一致：${diff.added.size + diff.dropped.size} 只变化"
        else -> "较上次：新增 ${diff.added.size} 只 · 掉出 ${diff.dropped.size} 只"
    }
    Text(text = text, color = StockColors.SubText, fontSize = NOTE_FONT.sp, modifier = Modifier.padding(top = 2.dp))
}

@Composable
private fun ToggleRow(state: StrategyUiState) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text = if (state.onlyPicked) "只看入选（点击切回全部）" else "全部结果（点击只看入选）",
            color = StockColors.Accent,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.clickable { state.toggleOnlyPicked() },
        )
        Spacer(Modifier.weight(1f))
        Text("排序", color = StockColors.SubText, fontSize = NOTE_FONT.sp)
        ResultSort.entries.forEach { sort ->
            Text(
                text = sort.label,
                color = if (sort == state.sort) StockColors.Accent else StockColors.SubText,
                fontSize = NOTE_FONT.sp,
                fontWeight = if (sort == state.sort) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .clickable { state.selectSort(sort) },
            )
        }
    }
}

@Composable
private fun NoteLine(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = NOTE_FONT.sp,
        // 规则摘要现在要写到「选股+筛选+买入+卖出+权重」，两行会把买入口径截掉，留三行
        maxLines = 3,
        modifier = Modifier.padding(top = 2.dp),
    )
}
