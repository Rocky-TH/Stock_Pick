package com.stockpick.app.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.strategy.StrategyRulesBuilder
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import kotlinx.coroutines.CoroutineScope

private const val CARD_TITLE_FONT = 13
private const val CARD_COUNT_FONT = 11
private const val CARD_PADDING = 10
private const val ROW_GAP = 1

/** 池卡片上的两个入口：点名称进池内页，点右侧「设置」开弹窗。 */
private class PoolRowActions(val onOpen: () -> Unit, val onSettings: () -> Unit)

/**
 * 股票池列表：每张卡片只有「名字 + 共几只」，编辑类动作收进右侧设置弹窗。
 *
 * 列表页只回答"我有哪些池、各有多少票"，具体改哪只票要先进去——
 * 这样一屏能放更多池，也不会让四个按钮把每张卡片撑成一大块。
 */
@Suppress("LongMethod") // 页面本体只有"进池页 / 列表 / 挂弹窗"三段，状态集中在这里才不会被拆散
@Composable
fun PoolTab(ctx: ManagerContext, snapshot: ManageSnapshot, scope: CoroutineScope) {
    var creating by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf<StockPool?>(null) }
    var renaming by remember { mutableStateOf<StockPool?>(null) }
    var editing by remember { mutableStateOf<StockPool?>(null) }
    var deleting by remember { mutableStateOf<StockPool?>(null) }
    var binding by remember { mutableStateOf<StockPool?>(null) }
    var detailId by remember { mutableStateOf<String?>(null) }

    val detail = detailId?.let { id -> snapshot.pools.firstOrNull { it.id == id } }
    if (detail != null) {
        PoolDetailPage(
            ctx = ctx,
            pool = detail,
            strategies = snapshot.strategies,
            scope = scope,
            onBack = { detailId = null },
        )
        return
    }

    PoolList(
        snapshot = snapshot,
        actions = PoolListActions(
            onCreate = { creating = true },
            onOpen = { detailId = it.id },
            onSettings = { settings = it },
        ),
    )
    PoolDialogs(
        ctx = ctx,
        scope = scope,
        snapshot = snapshot,
        creating = creating,
        settings = settings,
        renaming = renaming,
        editing = editing,
        deleting = deleting,
        binding = binding,
        onCreating = { creating = it },
        onSettingsChange = { settings = it },
        onRenaming = { renaming = it },
        onEditing = { editing = it },
        onDeleting = { deleting = it },
        onBinding = { binding = it },
    )
}

/** 列表上的三个入口：新建、进池、开设置，打包传入避免四参数签名。 */
private class PoolListActions(
    val onCreate: () -> Unit,
    val onOpen: (StockPool) -> Unit,
    val onSettings: (StockPool) -> Unit,
)

@Composable
private fun PoolList(snapshot: ManageSnapshot, actions: PoolListActions) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionHeader(
            "股票池",
            "点池名进池管股票；右侧「设置」改名/调开关/删除。定时分时只为「保留本地数据」打开的池抓",
        )
        if (snapshot.pools.isEmpty()) {
            Text(
                text = "还没有股票池。先点下面「新建股票池」建一个，再进池内用「搜索添加」按条件挑股。",
                fontSize = CARD_COUNT_FONT.sp,
                color = StockColors.SubText,
            )
        }
        snapshot.pools.forEach { pool ->
            PoolRow(
                pool = pool,
                binding = StrategyRulesBuilder.bindingSummary(snapshot.strategies, pool),
                actions = PoolRowActions(onOpen = { actions.onOpen(pool) }, onSettings = { actions.onSettings(pool) }),
            )
        }
        Button(onClick = actions.onCreate) { Text("新建股票池") }
    }
}

@Composable
private fun PoolRow(pool: StockPool, binding: String, actions: PoolRowActions) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_PADDING.dp, vertical = CARD_PADDING.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f).clickable(onClick = actions.onOpen),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP.dp),
            ) {
                Text(
                    text = pool.name + if (pool.builtIn) "  · 内置" else "",
                    fontSize = CARD_TITLE_FONT.sp,
                    fontWeight = FontWeight.Medium,
                    color = StockColors.Text,
                )
                Text(
                    text = "共 ${pool.symbols.size} 只 · $binding",
                    fontSize = CARD_COUNT_FONT.sp,
                    color = StockColors.SubText,
                )
            }
            SmallAction("设置 ▸") { actions.onSettings() }
        }
    }
}

/** 池列表上的几个弹窗：新建、设置、改名、编辑代码、删除、策略绑定，集中挂载避免状态散在各处。 */
@Suppress("LongParameterList", "LongMethod") // 六个弹窗开关 + 六个写入回调，拆开只会把同一份状态拆成多层
@Composable
private fun PoolDialogs(
    ctx: ManagerContext,
    scope: CoroutineScope,
    snapshot: ManageSnapshot,
    creating: Boolean,
    settings: StockPool?,
    renaming: StockPool?,
    editing: StockPool?,
    deleting: StockPool?,
    binding: StockPool?,
    onCreating: (Boolean) -> Unit,
    onSettingsChange: (StockPool?) -> Unit,
    onRenaming: (StockPool?) -> Unit,
    onEditing: (StockPool?) -> Unit,
    onDeleting: (StockPool?) -> Unit,
    onBinding: (StockPool?) -> Unit,
) {
    PoolSetupDialogs(
        ctx = ctx,
        scope = scope,
        creating = creating,
        renaming = renaming,
        onCreating = onCreating,
        onRenaming = onRenaming,
    )
    PoolSettingsHost(
        ctx = ctx,
        scope = scope,
        settings = settings,
        targets = SettingsTargets(
            rename = onRenaming,
            editSymbols = onEditing,
            bind = onBinding,
            delete = onDeleting,
            dismiss = { onSettingsChange(null) },
        ),
    )
    PoolEditDialogs(
        ctx = ctx,
        scope = scope,
        editing = editing,
        deleting = deleting,
        onEditing = onEditing,
        onDeleting = onDeleting,
    )
    binding?.let { pool ->
        PoolStrategyDialog(
            pool = pool,
            strategies = snapshot.strategies,
            onSave = { ids ->
                onBinding(null)
                ctx.run(scope) { ctx.repository.setPoolStrategies(pool.id, ids) }
            },
            onDismiss = { onBinding(null) },
        )
    }
}

/** 设置弹窗里点了要输入的动作，先把设置弹窗关掉再开目标弹窗，交给宿主处理。 */
private class SettingsTargets(
    val rename: (StockPool?) -> Unit,
    val editSymbols: (StockPool?) -> Unit,
    val bind: (StockPool?) -> Unit,
    val delete: (StockPool?) -> Unit,
    val dismiss: () -> Unit,
)

@Suppress("LongParameterList") // 设置弹窗宿主：上下文、作用域、当前池、四个动作，都是必需输入
@Composable
private fun PoolSettingsHost(
    ctx: ManagerContext,
    scope: CoroutineScope,
    settings: StockPool?,
    targets: SettingsTargets,
) {
    val pool = settings ?: return
    val onDismiss = targets.dismiss
    PoolSettingsDialog(
        pool = pool,
        onRename = { onDismiss(); targets.rename(pool) },
        onEditSymbols = { onDismiss(); targets.editSymbols(pool) },
        onBindStrategy = { onDismiss(); targets.bind(pool) },
        onDelete = { onDismiss(); targets.delete(pool) },
        onKeepLocalData = { keep ->
            onDismiss()
            ctx.run(scope) { ctx.repository.setPoolLocalData(pool.id, keep) }
        },
        onDismiss = onDismiss,
    )
}

@Suppress("LongParameterList") // 建池与改名两个弹窗，共用同一份写盘入口
@Composable
private fun PoolSetupDialogs(
    ctx: ManagerContext,
    scope: CoroutineScope,
    creating: Boolean,
    renaming: StockPool?,
    onCreating: (Boolean) -> Unit,
    onRenaming: (StockPool?) -> Unit,
) {
    if (creating) {
        PoolDialog(
            title = "新建股票池",
            draft = PoolDraft("", PoolKind.CUSTOM, ""),
            onConfirm = { draft ->
                onCreating(false)
                ctx.run(scope) { ctx.repository.createPool(draft.name, draft.kind, draft.symbols) }
            },
            onDismiss = { onCreating(false) },
        )
    }
    renaming?.let { pool ->
        TextInputDialog(
            spec = InputSpec("重命名股票池", pool.name, "新名称"),
            onConfirm = { name ->
                onRenaming(null)
                ctx.run(scope) { ctx.repository.renamePool(pool.id, name) }
            },
            onDismiss = { onRenaming(null) },
        )
    }
}

@Suppress("LongParameterList") // 编辑代码与删除两个弹窗，共用同一份写盘入口
@Composable
private fun PoolEditDialogs(
    ctx: ManagerContext,
    scope: CoroutineScope,
    editing: StockPool?,
    deleting: StockPool?,
    onEditing: (StockPool?) -> Unit,
    onDeleting: (StockPool?) -> Unit,
) {
    editing?.let { pool ->
        TextInputDialog(
            spec = InputSpec("编辑代码", pool.symbols.joinToString(", "), "逗号或换行分隔", multiline = true),
            onConfirm = { codes ->
                onEditing(null)
                ctx.run(scope) { ctx.repository.setPoolSymbols(pool.id, codes) }
            },
            onDismiss = { onEditing(null) },
        )
    }
    deleting?.let { pool ->
        ConfirmDialog(
            title = "删除股票池",
            message = "将删除「${pool.name}」（${pool.symbols.size} 只）。此操作不可撤销，确定吗？",
            confirmLabel = "删除",
            onConfirm = {
                onDeleting(null)
                ctx.run(scope) { ctx.repository.deletePool(pool.id) }
            },
            onDismiss = { onDeleting(null) },
        )
    }
}

/**
 * 池设置弹窗：改名、编辑代码、策略绑定、保留本地数据、删除。
 *
 * 保留本地数据在弹窗里直接切（一次点完即生效），改名与编辑代码需要输入，
 * 点开后先关本弹窗再打开输入框——避免两个 AlertDialog 叠在一起抢焦点。
 */
@Suppress("LongParameterList") // 池配置弹窗：池 + 五个动作 + 关闭，是同一件事的七种输入
@Composable
fun PoolSettingsDialog(
    pool: StockPool,
    onRename: () -> Unit,
    onEditSymbols: () -> Unit,
    onBindStrategy: () -> Unit,
    onDelete: () -> Unit,
    onKeepLocalData: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("「${pool.name}」设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("共 ${pool.symbols.size} 只", fontSize = CARD_COUNT_FONT.sp, color = StockColors.SubText)
                SettingsAction("改名", "当前：${pool.name}", onRename)
                SettingsAction("编辑代码", "逗号或换行分隔，整体替换", onEditSymbols)
                SettingsAction("策略绑定", "${boundCountText(pool)} · 只让这个池跑指定策略", onBindStrategy)
                KeepLocalDataRow(pool.keepLocalData, onKeepLocalData)
                SettingsAction("删除股票池", "删除后池内代码一并移除", onDelete, danger = true)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Suppress("LongParameterList") // 一行动作：标题、副标题、点击、是否危险色，正好四样
@Composable
private fun SettingsAction(title: String, subtitle: String, onClick: () -> Unit, danger: Boolean = false) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
    ) {
        Text(title, fontSize = CARD_TITLE_FONT.sp, color = if (danger) StockColors.Accent else StockColors.Text)
        Text(subtitle, fontSize = CARD_COUNT_FONT.sp, color = StockColors.SubText)
    }
}

@Composable
private fun KeepLocalDataRow(keep: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("保留本地数据", fontSize = CARD_TITLE_FONT.sp, color = StockColors.Text)
            Text(
                if (keep) "定时同步本池分时并入库存档" else "不同步分时，库里已有分时会被清掉",
                fontSize = CARD_COUNT_FONT.sp,
                color = StockColors.SubText,
            )
        }
        Switch(checked = keep, onCheckedChange = onChange)
    }
}
