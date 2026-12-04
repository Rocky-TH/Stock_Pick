package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import kotlinx.coroutines.launch

/** 股票池行上的四个动作 + 「保留本地数据」开关。 */
private class PoolActions(
    val onAdd: () -> Unit,
    val onRename: () -> Unit,
    val onSymbols: () -> Unit,
    val onDelete: () -> Unit,
    val onKeepLocalData: (Boolean) -> Unit,
)

@Suppress("LongMethod") // Compose 组合清单：池列表 + 四个弹窗入口，拆分会打断同一份状态
@Composable
fun PoolTab(ctx: ManagerContext, snapshot: ManageSnapshot) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<StockPool?>(null) }
    var editing by remember { mutableStateOf<StockPool?>(null) }
    var deleting by remember { mutableStateOf<StockPool?>(null) }
    var adding by remember { mutableStateOf<StockPool?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader(
            "股票池",
            "股票池全部由你自建；添加股票支持名称/代码搜索，并按价格、总市值、行业筛选。" +
                "定时同步只为「保留本地数据」打开的池抓分时",
        )
        if (snapshot.pools.isEmpty()) {
            Text(
                text = "还没有股票池。先点下面「新建股票池」建一个，再用池内的「搜索添加」按条件挑股。",
                fontSize = 12.sp,
                color = StockColors.SubText,
            )
        }
        snapshot.pools.forEach { pool ->
            PoolRow(
                pool = pool,
                actions = PoolActions(
                    onAdd = { adding = pool },
                    onRename = { renaming = pool },
                    onSymbols = { editing = pool },
                    onDelete = { deleting = pool },
                    onKeepLocalData = { keep -> ctx.run(scope) { ctx.repository.setPoolLocalData(pool.id, keep) } },
                ),
            )
        }
        Button(onClick = { creating = true }) { Text("新建股票池") }
    }

    if (creating) {
        PoolDialog(
            title = "新建股票池",
            draft = PoolDraft("", PoolKind.CUSTOM, ""),
            onConfirm = { draft ->
                creating = false
                ctx.run(scope) { ctx.repository.createPool(draft.name, draft.kind, draft.symbols) }
            },
            onDismiss = { creating = false },
        )
    }
    renaming?.let { pool ->
        TextInputDialog(
            spec = InputSpec("重命名股票池", pool.name, "新名称"),
            onConfirm = { name ->
                renaming = null
                ctx.run(scope) { ctx.repository.renamePool(pool.id, name) }
            },
            onDismiss = { renaming = null },
        )
    }
    editing?.let { pool ->
        TextInputDialog(
            spec = InputSpec("编辑代码", pool.symbols.joinToString(", "), "逗号或换行分隔", multiline = true),
            onConfirm = { codes ->
                editing = null
                ctx.run(scope) { ctx.repository.setPoolSymbols(pool.id, codes) }
            },
            onDismiss = { editing = null },
        )
    }
    deleting?.let { pool ->
        ConfirmDialog(
            title = "删除股票池",
            message = "将删除「${pool.name}」（${pool.symbols.size} 只）。此操作不可撤销，确定吗？",
            confirmLabel = "删除",
            onConfirm = {
                deleting = null
                ctx.run(scope) { ctx.repository.deletePool(pool.id) }
            },
            onDismiss = { deleting = null },
        )
    }
    adding?.let { pool ->
        PoolAddDialog(
            ctx = ctx,
            pool = pool,
            onDismiss = { adding = null },
        )
    }
}

@Composable
private fun PoolRow(pool: StockPool, actions: PoolActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(pool.name + if (pool.builtIn) "  · 内置" else "", fontSize = 14.sp)
            Text("${pool.kind.label()} · 共 ${pool.symbols.size} 只", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("保留本地数据", fontSize = 12.sp)
                    Text(
                        if (pool.keepLocalData) "定时同步本池分时并入库存档" else "不同步分时，库里已有分时会被清掉",
                        fontSize = 10.sp,
                        color = StockColors.SubText,
                    )
                }
                Switch(
                    checked = pool.keepLocalData,
                    onCheckedChange = actions.onKeepLocalData,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = actions.onAdd) { Text("搜索添加") }
                TextButton(onClick = actions.onRename) { Text("改名") }
                TextButton(onClick = actions.onSymbols) { Text("编辑代码") }
                TextButton(onClick = actions.onDelete) { Text("删除") }
            }
        }
    }
}
