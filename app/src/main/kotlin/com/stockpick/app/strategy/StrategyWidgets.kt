package com.stockpick.app.strategy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.ui.CompactChip
import com.stockpick.app.ui.ExpandHint
import com.stockpick.core.designsystem.StockColors

internal const val LIMIT_SMALL = 50
internal const val LIMIT_MID = 100
internal const val LIMIT_LARGE = 200

/** 数量档位；[FULL_POOL] 表示跑整池（全 A 约 5565 只）。 */
internal val LIMIT_OPTIONS = listOf(LIMIT_SMALL, LIMIT_MID, LIMIT_LARGE, FULL_POOL)

internal const val CHIP_FONT = 11
internal const val NOTE_FONT = 10
internal const val ROW_FONT = 13
internal const val THIN_DIVIDER = 0.5
internal const val BUTTON_RADIUS = 4
internal const val COMPACT_GAP = 6

/**
 * 顶部工具条：第一行选股票池，第二行把「数量档位 + 仅缓存 + 运行」压在同一行。
 *
 * 用自绘的紧凑 chip（约 22dp）替代 Material FilterChip（32dp + 内边距），
 * 两行标签合计从约 90dp 压到约 60dp，把高度留给结果列表。
 */
@Composable
internal fun StrategyToolbar(
    state: StrategyUiState,
    onRun: () -> Unit,
    onSelectPool: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 4.dp),
    ) {
        PoolChips(state, onSelectPool)
        RunControls(state, onRun)
        if (state.running) {
            LinearProgressIndicator(
                progress = { state.ratio },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                color = StockColors.Accent,
                trackColor = StockColors.Divider,
            )
        }
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

@Composable
private fun PoolChips(state: StrategyUiState, onSelectPool: (String) -> Unit) {
    if (state.pools.isEmpty()) {
        Text(
            "还没有股票池：到「我的 → 股票池」新建，再用「搜索添加」挑股",
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.padding(vertical = 3.dp),
        )
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(COMPACT_GAP.dp)) {
        items(state.pools, key = { it.id }) { pool ->
            CompactChip(
                text = if (pool.symbols.isEmpty()) pool.name else "${pool.name} ${pool.symbols.size}",
                selected = pool.id == state.selectedPoolId,
                onClick = { onSelectPool(pool.id) },
            )
        }
    }
}

@Composable
private fun RunControls(state: StrategyUiState, onRun: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LimitChips(state, Modifier.weight(1f))
        Button(
            onClick = onRun,
            enabled = !state.running && state.selectedPoolId != null,
            shape = RoundedCornerShape(BUTTON_RADIUS.dp),
            colors = ButtonDefaults.buttonColors(containerColor = StockColors.Accent),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.padding(start = 6.dp),
        ) {
            Text(if (state.running) "分析中" else "运行", fontSize = CHIP_FONT.sp)
        }
    }
    if (!state.running && state.selectedPoolId == null) {
        Text("先选一个股票池，再点「运行」", color = StockColors.SubText, fontSize = NOTE_FONT.sp)
    }
}

/** 数量胶囊：全池 / 各档只数 + 仅缓存。横滚，不换行把运行按钮挤掉。 */
@Composable
private fun LimitChips(state: StrategyUiState, modifier: Modifier = Modifier) {
    LazyRow(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(COMPACT_GAP.dp),
    ) {
        item { Text("数量", color = StockColors.SubText, fontSize = NOTE_FONT.sp) }
        items(LIMIT_OPTIONS) { value ->
            CompactChip(
                text = if (value == FULL_POOL) "全池" else "$value",
                selected = state.limit == value,
                onClick = { state.selectLimit(value) },
            )
        }
        item {
            CompactChip(
                text = "仅缓存",
                selected = state.offline,
                onClick = { state.toggleOffline() },
            )
        }
    }
}

/**
 * 运行结果：默认只给一行概况（入选数 / 用时 / 数据口径 / 较上次）。
 *
 * 规则摘要、失败分布、新增掉出名单这些只在点「详情」后出现——
 * 平时看得最多的是"选出来几只、要不要点进去看"，长文本挡在这里反而碍事。
 */
@Composable
internal fun StrategySummary(state: StrategyUiState, onToggleDetails: () -> Unit) {
    val report = state.report ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("入选 ", color = StockColors.SubText, fontSize = NOTE_FONT.sp)
            Text("${report.picked}", color = StockColors.Accent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(" / ${report.analyzed} 只", color = StockColors.SubText, fontSize = NOTE_FONT.sp)
            Spacer(Modifier.weight(1f))
            Text("${report.elapsedMs / SECOND}s", color = StockColors.SubText, fontSize = NOTE_FONT.sp)
            Spacer(Modifier.padding(horizontal = 4.dp))
            ExpandHint(state.showDetails, "详情", onToggleDetails)
        }
        Text(
            text = overviewLine(report, state.diff),
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp),
        )
        if (state.showDetails) SummaryDetails(report, state.diff)
        ToggleRow(state)
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

/** 概况一行：池名 + 取样范围 + 缓存口径 + 失败数 + 与上次的差异。 */
private fun overviewLine(report: RunReport, diff: RunDiff?): String = buildString {
    append(report.poolName.ifBlank { "股票池" })
    append(if (report.fullPool) "·全池" else "·前${report.analyzed}只")
    append(" · 缓存命中 ${report.cacheHits}")
    if (!report.offline) append("/补抓 ${report.fetched}")
    if (report.failed > 0) append(" · 失败 ${report.failed}")
    append(" · ")
    append(
        when {
            diff == null -> "首次运行"
            !diff.changed -> "与上次一致"
            else -> "较上次 +${diff.added.size}/-${diff.dropped.size}"
        },
    )
}

@Suppress("LongMethod") // 详情区就是几行口径说明的堆叠，拆开反而要在多层之间传 report
@Composable
private fun SummaryDetails(report: RunReport, diff: RunDiff?) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.padding(top = 3.dp)) {
        NoteLine("规则：${report.rulesText}", StockColors.SubText, maxLines = 3)
        NoteLine(
            buildString {
                append("数据：")
                append(if (report.offline) "仅缓存" else "自动补抓")
                append("，命中 ${report.cacheHits} 只")
                if (!report.offline) append("、补抓 ${report.fetched} 只")
                if (report.filtered > 0) append("、条件淘汰 ${report.filtered} 只")
                append("；持仓 ${report.heldCount} 只按真实成本判定")
            },
            StockColors.SubText,
        )
        diff?.takeIf { it.changed }?.let {
            NoteLine("新增：${it.added.take(CODES_IN_LINE).joinToString(" ")}", StockColors.Accent)
            NoteLine("掉出：${it.dropped.take(CODES_IN_LINE).joinToString(" ")}", StockColors.SubText)
        }
        report.failureBreakdown?.let { NoteLine("失败分布：$it", StockColors.SubText) }
        report.failureSample?.let { NoteLine("失败样例：$it", StockColors.SubText) }
    }
}

@Composable
private fun ToggleRow(state: StrategyUiState) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
        Text(
            text = if (state.onlyPicked) "只看入选 ▾" else "全部结果 ▾",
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
private fun NoteLine(text: String, color: Color, maxLines: Int = 2) {
    Text(
        text = text,
        color = color,
        fontSize = NOTE_FONT.sp,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 详情里每条名单最多列这么多个代码，再多就看列表。 */
private const val CODES_IN_LINE = 8
private const val SECOND = 1000.0

