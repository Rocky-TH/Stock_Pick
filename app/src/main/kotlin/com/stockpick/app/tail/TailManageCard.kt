package com.stockpick.app.tail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.ui.CompactChip
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.strategy.tail.TailBatch
import com.stockpick.domain.strategy.tail.TailSchedule
import java.util.Locale

/**
 * 「策略管理」页里的尾盘战法分组：开关、定时、范围、四组参数、上次扫描结论都在这里配。
 *
 * 为什么尾盘要单独成组而不是塞进五类：五类的合并口径是「每类取第一条启用项」，
 * 尾盘是另一套时间窗（14:30 扫描、14:35 买入、次日 9:30 处置），参数塞进任何一类都会
 * 把盘中口径污染掉。所以它在策略管理里以「独立战法」出现，卡片只做配置，
 * 运行仍回选股页的尾盘模式（同一份配置，两处改完立即一致）。
 */
@Composable
fun TailManageSection(deps: TailUiDeps?, onOpenTail: () -> Unit) {
    if (deps == null) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = remember(deps) { TailScreenModel(deps, scope, context) }
    var settings by remember { mutableStateOf(false) }
    LaunchedEffect(model) { model.load() }
    val state = model.state()
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            TailManageHead(state.config.autoScan, model::setAuto)
            TailManageLines(state.config, state.batch, deps.pools)
            TailScopeChips(state.config, deps.pools, model::setScope)
            TailManageActions(
                running = state.running,
                onSettings = { settings = true },
                onOpenTail = onOpenTail,
            )
            state.message?.let {
                Text(it, color = StockColors.Accent, fontSize = FONT_SMALL.sp)
            }
            Text(
                text = "尾盘不参与上面五类合并：它自带扫描时点与次日处置窗口，改完参数在选股页「尾盘战法」里重跑即可",
                color = StockColors.SubText,
                fontSize = FONT_SMALL.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
    if (settings) TailSettingsDialog(model) { settings = false }
}

/** 首行：标题 + 「独立战法」标记 + 定时开关。 */
@Composable
private fun TailManageHead(autoScan: Boolean, onAuto: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("尾盘战法", color = StockColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text("独立战法", color = StockColors.SubText, fontSize = FONT_SMALL.sp)
        Spacer(Modifier.weight(1f))
        Text(
            text = if (autoScan) "定时开" else "定时关",
            color = if (autoScan) StockColors.Accent else StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
        Switch(
            checked = autoScan,
            onCheckedChange = onAuto,
            modifier = Modifier.padding(start = 4.dp).heightIn(max = 32.dp),
        )
    }
}

/** 中间三行：扫描/处置时点与范围、上次扫描结论、最近一次回执。 */
@Composable
private fun TailManageLines(config: TailConfig, batch: TailBatch?, pools: List<StockPool>) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.padding(top = 1.dp)) {
        Text(
            text = tailTimeline(config, pools),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
        Text(
            text = tailBatchLine(batch),
            color = if (batch != null) StockColors.Text else StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
    }
}

/** 定时扫描范围：所有股票池或某个自建池；改完立即重排定时，与选股页手动运行互不影响。 */
@Composable
private fun TailScopeChips(config: TailConfig, pools: List<StockPool>, onScope: (String) -> Unit) {
    LazyRow(
        modifier = Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item { Text("定时范围", color = StockColors.SubText, fontSize = FONT_SMALL.sp) }
        item {
            CompactChip(
                text = "所有股票池",
                selected = config.poolId == TailConfig.ALL_POOLS,
                onClick = { onScope(TailConfig.ALL_POOLS) },
            )
        }
        items(pools, key = { it.id }) { pool ->
            CompactChip(
                text = pool.name,
                selected = config.poolId == pool.id,
                onClick = { onScope(pool.id) },
            )
        }
    }
}

/** 底部动作行：改参数/定时，或直接跳到选股页的尾盘模式跑一次。 */
@Composable
private fun TailManageActions(running: Boolean, onSettings: () -> Unit, onOpenTail: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TailManageAction("参数与定时", onSettings)
        TailManageAction(if (running) "选股页扫描中" else "去选股页运行 ›", onOpenTail)
    }
}

@Composable
private fun TailManageAction(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 26.dp),
    ) {
        Text(text, color = StockColors.Accent, fontSize = FONT_BODY.sp, maxLines = 1)
    }
}

/**
 * 池名回退：`poolId` 指向已删除的池时不能悄悄说成「所有股票池」——那会让用户以为定时扫的是全部池。
 * 这种情况直接把原始 id 与「已删除」标出来，提示重选一次范围。
 */
private fun scopeName(config: TailConfig, pools: List<StockPool>): String {
    if (config.poolId == TailConfig.ALL_POOLS) return "所有股票池"
    return pools.firstOrNull { it.id == config.poolId }?.name ?: "${config.poolId}（已删除）"
}

/** 一行时间线：下次扫描 / 次日处置 / 扫描范围，把配置翻译成人能核对的时间点。 */
internal fun tailTimeline(config: TailConfig, pools: List<StockPool>): String {
    val now = System.currentTimeMillis()
    val scan = whenText(TailSchedule.nextScanAt(now, config.scanTime))
    val exit = whenText(TailSchedule.nextExitAt(now, config.sellStart()))
    return "扫描 $scan · 处置 $exit · 范围 ${scopeName(config, pools)} · 扫描点 ${config.scanTime}"
}

/** 上次扫描一行：没跑过就直说，跑过给时间、池、数量与耗时。 */
internal fun tailBatchLine(batch: TailBatch?): String {
    if (batch == null) return "还没扫过：到选股页「尾盘战法」点「运行」，或等定时到点自动扫"
    return String.format(
        Locale.CHINA,
        "上次 %s · %s · 分析 %d 只 · 可买 %d / 观察 %d · 用时 %.1f 秒",
        whenText(batch.scannedAt),
        batch.poolName.ifBlank { "股票池" },
        batch.analyzed,
        batch.picked,
        batch.watched,
        batch.elapsedMs / MS_PER_SECOND,
    )
}

/** 毫秒 → 秒：摘要里的「用时 x.x 秒」。 */
private const val MS_PER_SECOND = 1000.0
