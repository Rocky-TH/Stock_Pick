package com.stockpick.app.strategy

import androidx.compose.foundation.background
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

/**
 * 工具条与摘要的字号：chip 13、说明 11、行内正文 14。
 *
 * M18 那版为了「一屏多放两行」把 chip 压到 11sp/22dp、说明压到 10sp，
 * 真机反馈是「组件太小、高度差太大」。现在 chip 约 28dp、按钮约 34dp，
 * 两者只差 6dp，视觉上是同一档控件；行距从 4dp 放到 8dp，标签不再连成一片。
 */
internal const val CHIP_FONT = 13
internal const val NOTE_FONT = 11
internal const val ROW_FONT = 14
internal const val THIN_DIVIDER = 0.5
internal const val BUTTON_RADIUS = 6
internal const val COMPACT_GAP = 8
internal const val TOOL_GAP = 8
internal const val TOOL_PAD_V = 7

/**
 * 顶部工具条：第一行选股票池，第二行选打法（综合选股 / 尾盘战法），
 * 第三行按打法切换控件：综合给「数量档位 + 仅缓存 + 运行」，尾盘给「定时状态 + 仅缓存 + 参数 + 运行」。
 *
 * 三行之间统一留 [TOOL_GAP]，控件高度按 28dp（chip）/ 34dp（按钮）排版，
 * 不再出现"一片矮 chip 挨着一个高按钮"的参差感。
 */
@Suppress("LongParameterList") // 状态 + 三个回调（运行/换池/尾盘参数），都是工具条直接要用的
@Composable
internal fun StrategyToolbar(
    state: StrategyUiState,
    onRun: () -> Unit,
    onSelectPool: (String) -> Unit,
    onTailSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
    ) {
        PoolChips(state, onSelectPool)
        ModeChips(state)
        if (state.mode == StrategyMode.TAIL) {
            TailControls(state, onRun, onTailSettings)
        } else {
            RunControls(state, onRun)
        }
        ProgressArea(state)
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

/** 打法切换：两个胶囊，选中哪个就决定下面列表与「运行」的含义。 */
@Composable
private fun ModeChips(state: StrategyUiState) {
    LazyRow(
        modifier = Modifier.padding(top = TOOL_GAP.dp),
        horizontalArrangement = Arrangement.spacedBy(COMPACT_GAP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item { Text("策略", color = StockColors.SubText, fontSize = NOTE_FONT.sp) }
        items(StrategyMode.entries.toList()) { mode ->
            CompactChip(text = mode.label, selected = state.mode == mode, onClick = { state.selectMode(mode) })
        }
    }
}

/** 尾盘模式的控制行：定时状态 + 仅缓存 + 参数入口 + 运行；数量档位对尾盘无意义，不显示。 */
@Composable
private fun TailControls(state: StrategyUiState, onRun: () -> Unit, onTailSettings: () -> Unit) {
    val tail = state.tail
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = TOOL_GAP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = when {
                tail == null -> "尾盘不可用"
                tail.config.autoScan -> "定时 ${tail.config.scanTime}"
                else -> "定时关"
            },
            color = if (tail?.config?.autoScan == true) StockColors.Accent else StockColors.SubText,
            fontSize = NOTE_FONT.sp,
        )
        Spacer(Modifier.weight(1f))
        if (tail != null) {
            CompactChip(text = "仅缓存", selected = state.offline, onClick = state::toggleOffline)
            Spacer(Modifier.padding(horizontal = 4.dp))
            CompactChip(text = "参数", selected = false, onClick = onTailSettings)
        }
        Button(
            onClick = onRun,
            enabled = !state.tailRunning && state.selectedPoolId != null,
            shape = RoundedCornerShape(BUTTON_RADIUS.dp),
            colors = ButtonDefaults.buttonColors(containerColor = StockColors.Accent),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = TOOL_PAD_V.dp),
            modifier = Modifier.padding(start = 6.dp),
        ) {
            Text(if (state.tailRunning) "扫描中" else "运行", fontSize = CHIP_FONT.sp)
        }
    }
}

/** 进度：综合选股看运行进度，尾盘看扫描进度，两者都显示在工具条里，滚动列表时也看得见。 */
@Composable
private fun ProgressArea(state: StrategyUiState) {
    val running = state.running || state.tailRunning
    if (!running) return
    LinearProgressIndicator(
        progress = { if (state.running) state.ratio else state.tailRatio },
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        color = StockColors.Accent,
        trackColor = StockColors.Divider,
    )
    Text(
        text = if (state.running) progressText(state) else tailProgressText(state),
        color = StockColors.SubText,
        fontSize = NOTE_FONT.sp,
        modifier = Modifier.padding(top = 1.dp),
    )
}

private fun tailProgressText(state: StrategyUiState): String {
    val progress = state.tail?.progress ?: (0 to 0)
    val percent = if (progress.second > 0) progress.first * PERCENT / progress.second else 0
    return "正在扫描 ${progress.first}/${progress.second} 只（$percent%）…"
}

/** 运行中的进度文案：放在工具条里，滚动列表时也一直看得见。 */
internal fun progressText(state: StrategyUiState): String {
    val total = state.total.takeIf { it > 0 } ?: state.limit
    val percent = if (total > 0) state.done * PERCENT / total else 0
    return "正在分析 ${state.done}/$total 只（$percent%）…"
}

private const val PERCENT = 100

@Composable
private fun PoolChips(state: StrategyUiState, onSelectPool: (String) -> Unit) {
    if (state.pools.isEmpty()) {
        Text(
            "还没有股票池：到「我的 → 股票池」新建，再用「搜索添加」挑股",
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(COMPACT_GAP.dp)) {
        // 首枚固定是「所有股票池」：合并各自建池，一次跑完再回来看分池结果
        if (state.customPools.isNotEmpty()) {
            item(key = StrategyRunner.ALL_POOLS_ID) {
                CompactChip(
                    text = "${StrategyRunner.ALL_POOLS_NAME} ${state.customPools.size}",
                    selected = state.isAllPools,
                    onClick = { onSelectPool(StrategyRunner.ALL_POOLS_ID) },
                )
            }
        }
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
        modifier = Modifier.fillMaxWidth().padding(top = TOOL_GAP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LimitChips(state, Modifier.weight(1f))
        Button(
            onClick = onRun,
            enabled = !state.running && state.selectedPoolId != null,
            shape = RoundedCornerShape(BUTTON_RADIUS.dp),
            colors = ButtonDefaults.buttonColors(containerColor = StockColors.Accent),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = TOOL_PAD_V.dp),
            modifier = Modifier.padding(start = 6.dp),
        ) {
            Text(if (state.running) "分析中" else "运行", fontSize = CHIP_FONT.sp)
        }
    }
    if (!state.running && state.selectedPoolId == null) {
        Text(
            "先选一个股票池，再点「运行」",
            color = StockColors.SubText,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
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
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("入选 ", color = StockColors.SubText, fontSize = NOTE_FONT.sp)
            Text("${report.picked}", color = StockColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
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
        GroupLines(report.groups)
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

/**
 * 分池结论：一池一行（池名 · 绑定 · 入选/分析 · 失败）。
 *
 * 单池时不重复渲染——概况行已经说了池名，规则行已带绑定说明；
 * 「所有股票池」时各池可能绑不同策略，必须逐池列清，否则看不出哪套绑定在起作用。
 */
@Composable
private fun GroupLines(groups: List<RunGroup>) {
    if (groups.size <= 1) return
    NoteLine("分池：", StockColors.SubText, maxLines = 1)
    groups.forEach { group ->
        NoteLine(
            text = "  ${group.poolName} · ${group.bindingText} · 入选 ${group.picked}/${group.analyzed}" +
                if (group.failed > 0) " · 失败 ${group.failed}" else "",
            color = StockColors.SubText,
            maxLines = 1,
        )
    }
}

@Composable
private fun NoteLine(text: String, color: Color, maxLines: Int = 2) {    Text(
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

