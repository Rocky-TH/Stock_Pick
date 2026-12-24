package com.stockpick.app.tail

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.ui.CompactChip
import com.stockpick.app.ui.ExpandHint
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.strategy.tail.TailBatch
import com.stockpick.domain.strategy.tail.TailDecision
import com.stockpick.domain.strategy.tail.TailSchedule
import com.stockpick.domain.strategy.tail.TailVerdict
import kotlinx.coroutines.launch
import java.util.Locale

/** 尾盘页依赖：运行器 + 落盘 + 排程 + 可选池（池来自 `ManageRepository.state`，切页时刷新）。 */
data class TailUiDeps(
    val runner: TailRunner,
    val store: TailStore,
    val scheduler: TailScheduler,
    val pools: List<StockPool>,
)

/**
 * 尾盘战法页：范围与定时 → 四组参数输入框 → 上次扫描结论（逐票可展开）。
 *
 * 参数用输入框而不是滑杆：尾盘口径是「涨幅 2%~5%、换手 4%~12%」这种硬阈值，
 * 手输数字比拖滑杆更容易对上别人给的口径；输入框按四组折叠，一屏不会糊成一片。
 */
@Composable
fun TailScreen(deps: TailUiDeps, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = remember(deps) { TailScreenModel(deps, scope, context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.notifyAllowed = it
    }
    LaunchedEffect(model) {
        model.load()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !model.notifyAllowed) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    TailBody(
        deps = deps,
        state = model.state(),
        onScope = model::setScope,
        onAuto = model::setAuto,
        onEdit = model::edit,
        onGroup = model::toggleGroup,
        onSaveParams = model::saveParams,
        onScan = model::scan,
        modifier = modifier,
    )
}

@Suppress("LongParameterList") // 页面回调一一对应上面的按钮，收成一个接口反而要绕一层
@Composable
private fun TailBody(
    deps: TailUiDeps,
    state: TailUiState,
    onScope: (String) -> Unit,
    onAuto: (Boolean) -> Unit,
    onEdit: (String, String) -> Unit,
    onGroup: (String) -> Unit,
    onSaveParams: () -> Unit,
    onScan: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().background(StockColors.Background)) {
        ScopeRow(deps.pools, state.config.poolId, onScope)
        ScheduleRow(state, deps.config2Text(state.config), onAuto, onScan)
        HorizontalDivider(color = StockColors.Divider, thickness = 0.5.dp)
        LazyColumn(modifier = Modifier.weight(1f)) {
            item { ParamsBlock(state, onEdit, onGroup, onSaveParams) }
            item { BatchSummary(state.batch) }
            val decisions = state.batch?.decisions.orEmpty()
            items(decisions, key = { it.code }) { DecisionRow(it) }
            if (decisions.isEmpty()) {
                item { EmptyHint(state.batch) }
            }
        }
        state.message?.let { Footer(it) }
    }
}

/** 范围 chip：所有股票池 + 每个自建池；内置池（全 A）不给选，避免一次扫几千只。 */
@Composable
private fun ScopeRow(pools: List<StockPool>, selected: String, onScope: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PAD_H.dp, vertical = SPACER.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CompactChip("所有股票池", selected == TailConfig.ALL_POOLS, onClick = { onScope(TailConfig.ALL_POOLS) })
        pools.filter { it.kind == PoolKind.CUSTOM }.forEach { pool ->
            CompactChip("${pool.name} ${pool.symbols.size}", selected == pool.id, onClick = { onScope(pool.id) })
        }
    }
}

/** 定时开关 + 两个时点 + 立即扫描 / 仅缓存；窗口提示放在副标题。 */
@Suppress("LongParameterList") // 状态 + 时点文案 + 两个回调，都是这一行直接要用的
@Composable
private fun ScheduleRow(
    state: TailUiState,
    scheduleText: String,
    onAuto: (Boolean) -> Unit,
    onScan: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = PAD_H.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("定时自动运行", color = StockColors.Text, fontSize = FONT_TITLE.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Switch(checked = state.config.autoScan, onCheckedChange = onAuto)
            Spacer(Modifier.weight(1f))
            TailAction(if (state.running) "扫描中 ${state.progress.first}/${state.progress.second}" else "立即扫描") {
                onScan(false)
            }
            Spacer(Modifier.width(8.dp))
            TailAction("仅缓存") { onScan(true) }
        }
        Text(
            text = scheduleText,
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
        val hint = when {
            !state.notifyAllowed -> "通知未开启：系统设置里允许通知后结果才会弹出"
            TailNotifier.channelBlocked(LocalContext.current) -> "通知通道被关掉了，结果只在页面上看"
            else -> "到点自动扫描并弹通知，点通知直接回到本页"
        }
        Text(hint, color = StockColors.SubText, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 1.dp))
        Spacer(Modifier.height(SPACER.dp))
    }
}

/** 时点说明：把下次扫描/处置的绝对时间写出来，比「14:30」更能确认排程生效。 */
private fun TailUiDeps.config2Text(config: TailConfig): String {
    val now = System.currentTimeMillis()
    val scan = whenText(TailSchedule.nextScanAt(now, config.scanTime))
    val exit = whenText(TailSchedule.nextExitAt(now, config.sellParams["卖出开始"].orEmpty().ifBlank { "09:30" }))
    return "下次扫描 $scan · 次日处置 $exit"
}

/** 毫秒 → 「MM-dd HH:mm」（本地时区），摘要与排程提示共用。 */
private fun whenText(epochMs: Long): String =
    TailSchedule.localText(epochMs).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))

private const val MS_PER_SECOND = 1000.0

/** 四组参数区（实现见 [TailParamsBlock]）：把页面状态裁剪成参数区需要的两件事。 */
@Suppress("LongParameterList") // 三个回调分别管「改值/展开/保存」，合并成接口只会多一层跳转
@Composable
private fun ParamsBlock(
    state: TailUiState,
    onEdit: (String, String) -> Unit,
    onGroup: (String) -> Unit,
    onSaveParams: () -> Unit,
) {
    TailParamsBlock(TailParamState(state.openGroup, state.editing), onEdit, onGroup, onSaveParams)
}

/** 上次扫描摘要：池、时间、入选/观察/淘汰、耗时、是否离线。 */
@Composable
private fun BatchSummary(batch: TailBatch?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAD_H.dp, vertical = SPACER.dp)
            .background(StockColors.Card, RoundedCornerShape(4.dp))
            .padding(PAD_H.dp),
    ) {
        Text("上次扫描", color = StockColors.Text, fontSize = FONT_TITLE.sp, fontWeight = FontWeight.SemiBold)
        if (batch == null) {
            Text("还没跑过：点「立即扫描」先跑一次", color = StockColors.SubText, fontSize = FONT_SMALL.sp)
            return@Column
        }
        val text = String.format(
            Locale.CHINA,
            "%s · %s · 分析 %d 只 · 入选 %d / 观察 %d / 淘汰 %d · 用时 %.1f 秒%s",
            batch.poolName.ifBlank { "股票池" },
            whenText(batch.scannedAt),
            batch.analyzed,
            batch.picked,
            batch.watched,
            batch.decisions.size - batch.picked - batch.watched,
            batch.elapsedMs / MS_PER_SECOND,
            if (batch.offline) " · 仅缓存" else "",
        )
        Text(text, color = StockColors.SubText, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

/** 逐票一行：名称 + 代码 + 得分 + 结论；点击展开理由与买卖计划。 */
@Composable
private fun DecisionRow(decision: TailDecision) {
    var open by remember(decision.code) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAD_H.dp, vertical = 3.dp)
            .background(StockColors.Card, RoundedCornerShape(4.dp))
            .clickable { open = !open }
            .padding(horizontal = PAD_H.dp, vertical = 5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(decision.name, color = StockColors.Text, fontSize = FONT_BODY.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(4.dp))
            Text(decision.code, color = StockColors.SubText, fontSize = FONT_SMALL.sp)
            Spacer(Modifier.weight(1f))
            Text(
                text = String.format(Locale.CHINA, "%.1f", decision.score),
                color = priceColor(decision.facts.changePct),
                fontSize = FONT_BODY.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(6.dp))
            VerdictChip(decision.verdict)
        }
        Text(
            text = "%+.2f%% · 换手 %.2f%% · 量比 %.2f".format(
                Locale.CHINA, decision.facts.changePct, decision.facts.turnoverRate, decision.facts.volRatio,
            ) + (decision.rejectReason?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
        if (open) DecisionDetail(decision)
    }
}

@Composable
private fun VerdictChip(verdict: TailVerdict) {
    val color = when (verdict) {
        TailVerdict.BUY -> StockColors.Up
        TailVerdict.WATCH -> StockColors.Accent
        TailVerdict.DROP -> StockColors.SubText
    }
    Text(
        text = when (verdict) {
            TailVerdict.BUY -> "可买"
            TailVerdict.WATCH -> "观察"
            TailVerdict.DROP -> "淘汰"
        },
        color = color,
        fontSize = FONT_SMALL.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .border(0.5.dp, color, RoundedCornerShape(3.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** 展开内容：分段得分 + 全部判定理由 + 分批买点与次日离场线。 */
@Composable
private fun DecisionDetail(decision: TailDecision) {
    Column(modifier = Modifier.padding(top = 3.dp)) {
        decision.scoreParts.forEach { part ->
            val note = if (part.note.isBlank()) "" else " · ${part.note}"
            Text(
                text = String.format(Locale.CHINA, "%s %.1f 分%s", part.label, part.score, note),
                color = StockColors.SubText,
                fontSize = FONT_SMALL.sp,
            )
        }
        if (decision.reasons.isNotEmpty()) {
            Text("判定理由", color = StockColors.Text, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 3.dp))
            decision.reasons.forEach { Text("· $it", color = StockColors.SubText, fontSize = FONT_SMALL.sp) }
        }
        decision.plan?.let { plan ->
            Text("买入计划", color = StockColors.Text, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 3.dp))
            plan.tranches.forEach {
                Text(
                    String.format(Locale.CHINA, "· %s 买入 %.0f%% · %s", it.time, it.weightPct, it.condition),
                    color = StockColors.SubText,
                    fontSize = FONT_SMALL.sp,
                )
            }
            Text("次日离场", color = StockColors.Text, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 3.dp))
            plan.sellLines.forEach { Text("· $it", color = StockColors.SubText, fontSize = FONT_SMALL.sp) }
        }
    }
}

@Composable
private fun EmptyHint(batch: TailBatch?) {
    if (batch == null) return
    Text(
        text = "这一批没有逐票结论：可能是取数失败（失败 ${batch.failed} 只），换「仅缓存」或稍后再试",
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
        modifier = Modifier.padding(horizontal = PAD_H.dp, vertical = SPACER.dp),
    )
}

@Composable
private fun Footer(message: String) {
    Text(
        text = message,
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = PAD_H.dp, vertical = 4.dp),
    )
}
