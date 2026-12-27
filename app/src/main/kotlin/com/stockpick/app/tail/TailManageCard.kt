@file:Suppress("TooManyFunctions") // 尾盘卡片按「头部/摘要/范围/动作/弹窗/文案」拆成小组件，拆文件只会让状态传递更绕

package com.stockpick.app.tail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.ui.CompactChip
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.ManageDefaults
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.strategy.tail.TailBatch
import com.stockpick.domain.strategy.tail.TailSchedule
import java.util.Locale

/**
 * 「策略管理」页里的尾盘战法条目：启用开关、定时、范围、绑定池、上次结论、立即扫描都在这一张卡上。
 *
 * 它是一条**独立战法**而不是第六类盘中策略：自带扫描时点（14:35 起分批买入）与次日处置窗口
 * （9:30~10:00），参数存在 tail-config.json，`stg-tail` 这条目只承担「启用/停用」与「被股票池绑定」。
 * 运行也不再跳到选股页——扫描、进度、逐票结论都在这张卡里完成，选股页只服务盘中五类。
 *
 * 范围口径：定时范围选「所有股票池」时扫**全部自建池**（绑定尾盘只做标记，不缩小范围）。
 * [openResults] 是通知点开的直达标记：进来先把落盘批次读出来，再直接弹结果弹窗，
 * 消费后回调 [onResultsOpened] 把标记清掉，避免下次进页面又弹一次。
 */
@Suppress("LongMethod", "LongParameterList") // 整段卡片（头部两开关 → 三行摘要 → 范围 chip → 动作 → 回执）+ 通知直达的两个入参，属于同一个作用域
@Composable
fun TailManageSection(
    deps: TailUiDeps?,
    strategy: StrategyItem?,
    onToggleStrategy: (Boolean) -> Unit,
    openResults: Boolean = false,
    onResultsOpened: () -> Unit = {},
) {
    if (deps == null) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = remember(deps) { TailScreenModel(deps, scope, context) }
    var settings by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(model) { model.load() }
    // 通知点开的直达标记：先重读落盘批次（后台扫描写的是磁盘），再弹结果弹窗，最后把标记清掉
    LaunchedEffect(openResults) {
        if (openResults) {
            model.load()
            results = true
            onResultsOpened()
        }
    }
    val state = model.state()
    val enabled = strategy?.enabled != false
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            TailManageHead(enabled, onToggleStrategy, state.config.autoScan, model::setAuto)
            TailManageLines(state.config, state.batch, deps.pools, enabled)
            TailScopeChips(state.config, deps.pools, model::setScope)
            TailManageActions(
                running = state.running,
                onSettings = { settings = true },
                onScan = {
                    if (!enabled) {
                        note = "尾盘战法已停用：先打开上面的「启用」开关再扫描"
                    } else {
                        note = null
                        model.scan(offline = false)
                    }
                },
                onResults = { results = true; note = null },
            )
            TailCardFooter(note ?: state.message)
        }
    }
    if (settings) TailSettingsDialog(model) { settings = false }
    if (results) TailResultDialog(model) { results = false }
}

/** 卡片底部：一行回执（停用/保存/扫描结果）+ 一句口径说明，说明尾盘与五类的关系。 */
@Composable
private fun TailCardFooter(note: String?) {
    note?.let { Text(it, color = StockColors.Accent, fontSize = FONT_SMALL.sp) }
    Text(
        text = "独立战法：不计入五类合并口径；默认扫描全部自选池",
        color = StockColors.SubText,
        fontSize = FONT_SMALL.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/** 首行：名称 + 「独立战法」标记 + 启用开关；次行定时开关。两个开关分开，避免混成"开了就是开"。 */
@Suppress("LongParameterList") // 两个开关各自的当前值与回调，四个参数是最小集合
@Composable
private fun TailManageHead(
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    autoScan: Boolean,
    onAuto: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TailHeadRow(checked = enabled, onChange = onEnabled) {
            Text("尾盘战法", color = StockColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            // 停用时的提示语比「独立战法」长得多，给它权重并按单行省略，开关才不会被挤出卡片
            Text(
                text = tailTag(enabled),
                color = if (enabled) StockColors.SubText else StockColors.Accent,
                fontSize = FONT_SMALL.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (enabled) "启用" else "已停用",
                color = if (enabled) StockColors.Accent else StockColors.SubText,
                fontSize = FONT_SMALL.sp,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        TailHeadRow(checked = autoScan, onChange = onAuto, muted = true) {
            Text(
                text = if (autoScan) "定时开" else "定时关",
                color = if (autoScan) StockColors.Accent else StockColors.SubText,
                fontSize = FONT_SMALL.sp,
            )
            // 提示语吃剩余宽度（不在末尾截断就会把开关挤出卡片右边界），开关永远贴右
            Text(
                text = "到点自动扫描并通知",
                color = StockColors.SubText,
                fontSize = FONT_SMALL.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 一行「文案 + 右侧开关」，两个开关共用同一种尺寸与间距，避免一个贴边一个被裁。 */
@Suppress("LongParameterList") // 选中值 / 回调 / 是否淡色 / 行内容，四段就是这一行的全部输入
@Composable
private fun TailHeadRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    muted: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = content)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            // 第二行（定时）用淡一档的轨道色，两个开关竖排时才不会看成一整条红胶囊
            colors = if (muted) {
                SwitchDefaults.colors(checkedTrackColor = StockColors.Accent.copy(alpha = 0.45f))
            } else {
                SwitchDefaults.colors()
            },
            modifier = Modifier.padding(start = 4.dp).heightIn(max = 32.dp),
        )
    }
}

/** 停用时把「独立战法」换成醒目的一句，页面上不用再解释为什么没扫。 */
private fun tailTag(enabled: Boolean): String = if (enabled) "独立战法" else "停用后定时与手动扫描都不会跑"

/** 中间三行：时点与范围、绑定池、上次扫描结论。 */
@Suppress("LongParameterList") // 配置、上次批次、池清单、启用状态：四行文案各读一份，拆开要重复传参
@Composable
private fun TailManageLines(config: TailConfig, batch: TailBatch?, pools: List<StockPool>, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.padding(top = 1.dp)) {
        Text(
            text = tailTimeline(config, pools),
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
        Text(
            text = tailBindingLine(pools),
            color = if (tailBoundPools(pools).isEmpty()) StockColors.SubText else StockColors.Text,
            fontSize = FONT_SMALL.sp,
        )
        Text(
            text = tailBatchLine(batch),
            color = if (batch != null && enabled) StockColors.Text else StockColors.SubText,
            fontSize = FONT_SMALL.sp,
        )
    }
}

/** 定时扫描范围：所有股票池（= 全部自建池）或某个自建池；改完立即重排定时。 */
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

/** 底部动作行：参数与定时、立即扫描、查看上次逐票结论。 */
@Suppress("LongParameterList") // 运行状态 + 三个动作入口，都是这一行直接要用的
@Composable
private fun TailManageActions(
    running: Boolean,
    onSettings: () -> Unit,
    onScan: () -> Unit,
    onResults: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TailManageAction("参数与定时", onSettings)
        TailManageAction(if (running) "扫描中…" else "立即扫描", onScan)
        TailManageAction("查看结果 ›", onResults)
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

/** 上次扫描的逐票结论：复用选股页那块面板，同一个模型、同一份落盘批次。 */
@Composable
private fun TailResultDialog(model: TailScreenModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("尾盘扫描结果", fontSize = 14.sp) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = RESULT_MAX)) {
                TailPanel(
                    model = model,
                    onSettings = {},
                    modifier = Modifier.fillMaxWidth(),
                    showSettingsAction = false,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭", fontSize = FONT_BODY.sp) } },
    )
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

/**
 * 绑定了尾盘战法的自建池：只用于显示「哪些池也想按尾盘口径看」。
 * M28 起绑定**不再收窄扫描范围**——「所有股票池」就是全部自建池，见 `tailScopePools`。
 */
internal fun tailBoundPools(pools: List<StockPool>): List<StockPool> =
    pools.filter { it.kind == PoolKind.CUSTOM && ManageDefaults.STRATEGY_TAIL in it.strategyIds }

/** 绑定说明一行：绑定只做标记，必须明说它不缩小定时范围，否则用户会以为少扫是数据丢了。 */
internal fun tailBindingLine(pools: List<StockPool>): String {
    val bound = tailBoundPools(pools)
    val total = pools.count { it.kind == PoolKind.CUSTOM }
    if (bound.isEmpty()) return "未绑定：定时范围仍是全部 $total 个自选池"
    return "绑定 ${bound.size} 个池：${bound.joinToString("、") { it.name }} · 不缩小扫描范围"
}

/** 上次扫描一行：没跑过就直说，跑过给时间、池、数量与耗时。 */
internal fun tailBatchLine(batch: TailBatch?): String {
    if (batch == null) return "还没扫过：点上面的「立即扫描」，或等定时到点自动扫"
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

/** 尾盘结果弹窗的高度上限：弹窗本身有内边距，留够一屏又不满屏。 */
private val RESULT_MAX = 460.dp
/** 毫秒 → 秒：摘要里的「用时 x.x 秒」。 */
private const val MS_PER_SECOND = 1000.0
