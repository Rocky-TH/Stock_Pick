package com.stockpick.app.tail

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.strategy.tail.TailBatch
import com.stockpick.domain.strategy.tail.TailDecision
import com.stockpick.domain.strategy.tail.TailPlan
import com.stockpick.domain.strategy.tail.TailSchedule
import com.stockpick.domain.strategy.tail.TailVerdict
import java.util.Locale

/** 尾盘战法依赖：运行器 + 落盘 + 排程 + 可选池（池来自 `ManageRepository.state`，切页时刷新）。 */
data class TailUiDeps(
    val runner: TailRunner,
    val store: TailStore,
    val scheduler: TailScheduler,
    val pools: List<StockPool>,
)

/**
 * 尾盘战法的结果面板：**策略管理 → 尾盘战法卡片里的「查看结果」弹窗**，不占任何底部 tab。
 *
 * 配置、定时与扫描都在这张卡片上（见 `TailManageCard`）；本面板只负责把上次扫描的结果读给人看：
 * 摘要（池/时间/数量/耗时）、逐票结论与首因。参数与定时收进 [TailSettingsDialog]，不占列表高度。
 *
 * [showSettingsAction] 为 false 时不显示头部的「参数与定时」——嵌在弹窗里时那个入口由外层卡片提供。
 */
@Suppress("LongParameterList") // 模型 + 设置入口 + 布局 + 是否显示头部设置按钮，嵌在弹窗里时要用
@Composable
internal fun TailPanel(
    model: TailScreenModel,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    showSettingsAction: Boolean = true,
) {
    val context = LocalContext.current
    // 通知权限随面板申请：尾盘是 App 里唯一会用到通知的入口
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.notifyAllowed = it
    }
    LaunchedEffect(model) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !model.notifyAllowed) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val state = model.state()
    var detail by remember { mutableStateOf<TailDecision?>(null) }
    LazyColumn(modifier = modifier.background(StockColors.Card)) {
        item { TailHead(state, onSettings, showSettingsAction) }
        val decisions = state.batch?.decisions.orEmpty()
        items(decisions, key = { it.code }) { decision -> TailRow(decision) { detail = decision } }
        if (decisions.isEmpty()) item { TailEmpty(state.batch) }
    }
    detail?.let { TailDecisionDialog(it, onDismiss = { detail = null }) }
}

/** 摘要区：定时状态 + 上次扫描口径 + 一行回执。 */
@Composable
private fun TailHead(state: TailUiState, onSettings: () -> Unit, showSettings: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAD_H.dp, vertical = SPACER.dp)
            .background(StockColors.Card, RoundedCornerShape(4.dp)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("尾盘战法", color = StockColors.Text, fontSize = FONT_TITLE.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (state.config.autoScan) "定时 ${state.config.scanTime} 开" else "定时关",
                color = if (state.config.autoScan) StockColors.Accent else StockColors.SubText,
                fontSize = FONT_SMALL.sp,
            )
            Spacer(Modifier.weight(1f))
            if (showSettings) TailAction("参数与定时", onSettings)
        }
        Text(
            text = scheduleText(state.config),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
            modifier = Modifier.padding(top = 1.dp),
        )
        Text(
            text = batchText(state.batch, state.running, state.progress),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
            modifier = Modifier.padding(top = 1.dp),
        )
        state.message?.let {
            Text(it, color = StockColors.Accent, fontSize = FONT_SMALL.sp, modifier = Modifier.padding(top = 1.dp))
        }
    }
    HorizontalDivider(color = StockColors.Divider, thickness = 0.5.dp)
}

/** 上次扫描一行：池、时间、分析/入选/观察/淘汰、耗时与口径。 */
private fun batchText(batch: TailBatch?, running: Boolean, progress: Pair<Int, Int>): String {
    if (running) return "正在扫描 ${progress.first}/${progress.second} 只…"
    if (batch == null) return "还没跑过：点卡片上的「立即扫描」先扫一次"
    return String.format(
        Locale.CHINA,
        "上次 %s · %s · 分析 %d 只 · 可买 %d / 观察 %d / 淘汰 %d · 用时 %.1f 秒%s",
        whenText(batch.scannedAt),
        batch.poolName.ifBlank { "股票池" },
        batch.analyzed,
        batch.picked,
        batch.watched,
        batch.decisions.size - batch.picked - batch.watched,
        batch.elapsedMs / MS_PER_SECOND,
        if (batch.offline) " · 仅缓存" else "",
    )
}

/** 逐票一行：名称 + 代码 + 得分 + 结论，第二行给当日关键事实与首因。 */
@Composable
private fun TailRow(decision: TailDecision, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = PAD_H.dp, vertical = 4.dp),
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
            text = String.format(
                Locale.CHINA,
                "%+.2f%% · 换手 %.2f%% · 量比 %.2f",
                decision.facts.changePct,
                decision.facts.turnoverRate,
                decision.facts.volRatio,
            ) + (decision.rejectReason?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
    }
    HorizontalDivider(color = StockColors.Divider, thickness = 0.5.dp)
}

@Composable
private fun TailEmpty(batch: TailBatch?) {
    Text(
        text = if (batch == null) {
            "点顶部「运行」扫一次：14:30 后判定涨幅/换手/量比/分时强弱，给出可买与次日处置线"
        } else {
            "这一批没有逐票结论：可能取数失败（失败 ${batch.failed} 只），换「仅缓存」或稍后再试"
        },
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
        modifier = Modifier.padding(horizontal = PAD_H.dp, vertical = SPACER.dp),
    )
}

/** 参数与定时弹窗：定时开关 + 两个时点 + 四组折叠参数（改动后点「保存参数」）。 */
@Composable
internal fun TailSettingsDialog(model: TailScreenModel, onDismiss: () -> Unit) {
    val state = model.state()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭", fontSize = FONT_BODY.sp) } },
        title = {
            Text(
                text = "尾盘战法设置",
                color = StockColors.Text,
                fontSize = FONT_TITLE.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = DIALOG_MAX_H.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                TailScheduleSection(state, model::setAuto)
                HorizontalDivider(
                    color = StockColors.Divider,
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
                TailParamsBlock(
                    TailParamState(state.openGroup, state.editing),
                    onEdit = model::edit,
                    onGroup = model::toggleGroup,
                    onSaveParams = model::saveParams,
                )
            }
        },
    )
}

/** 定时区：开关 + 下次扫描/处置时点 + 通知可用性 + 范围说明。 */
@Composable
private fun TailScheduleSection(state: TailUiState, onAuto: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("定时自动运行", color = StockColors.Text, fontSize = FONT_BODY.sp)
        Spacer(Modifier.width(6.dp))
        Switch(checked = state.config.autoScan, onCheckedChange = onAuto)
    }
    Text(scheduleText(state.config), color = StockColors.SubText, fontSize = FONT_SMALL.sp)
    Text(
        text = notifyHint(state, TailNotifier.channelBlocked(LocalContext.current)),
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
    )
    Text(
        text = "定时到点按「策略管理 → 尾盘战法」里选的定时范围扫描并弹通知；" +
            "卡片上的「立即扫描」也按同一个范围跑，两者互不改写",
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
        modifier = Modifier.padding(top = 1.dp),
    )
}

private fun notifyHint(state: TailUiState, blocked: Boolean): String = when {
    blocked -> "通知通道被关掉了，结果只在页面上看"
    !state.notifyAllowed -> "通知未开启：系统设置里允许通知后结果才会弹出"
    else -> "到点自动扫描并弹通知"
}

/** 时点说明：把下次扫描/处置的绝对时间写出来，比「14:30」更能确认排程生效。 */
private fun scheduleText(config: TailConfig): String {
    val now = System.currentTimeMillis()
    val scan = whenText(TailSchedule.nextScanAt(now, config.scanTime))
    val exit = whenText(TailSchedule.nextExitAt(now, config.sellStart()))
    return "下次扫描 $scan · 次日处置 $exit"
}

/** 毫秒 → 秒：摘要里的「用时 x.x 秒」。 */
private const val MS_PER_SECOND = 1000.0
