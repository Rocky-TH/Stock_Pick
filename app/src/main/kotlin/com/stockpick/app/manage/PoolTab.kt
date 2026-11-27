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
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool

/** 股票池行上的三个动作，打包传入避免参数膨胀。 */
private class PoolActions(
    val onRename: () -> Unit,
    val onSymbols: () -> Unit,
    val onDelete: () -> Unit,
)

@Suppress("LongMethod") // Compose 的组合清单，拆分会打断一次性的交互上下文
@Composable
fun PoolTab(ctx: ManagerContext, snapshot: ManageSnapshot) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<StockPool?>(null) }
    var editing by remember { mutableStateOf<StockPool?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader("股票池", "两个内置范围池 + 自选池；内置池的范围由交易所决定，不可删改")
        snapshot.pools.forEach { pool ->
            PoolRow(
                pool = pool,
                actions = PoolActions(
                    onRename = { renaming = pool },
                    onSymbols = { editing = pool },
                    onDelete = { ctx.run(scope) { ctx.repository.deletePool(pool.id) } },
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
}

@Composable
private fun PoolRow(pool: StockPool, actions: PoolActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(pool.name + if (pool.builtIn) "  · 内置" else "", fontSize = 14.sp)
            Text("${pool.kind.label()} · ${describeSize(pool)}", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            if (pool.kind == PoolKind.CUSTOM) {
                Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                    TextButton(onClick = actions.onRename) { Text("改名") }
                    TextButton(onClick = actions.onSymbols) { Text("编辑代码") }
                    TextButton(onClick = actions.onDelete) { Text("删除") }
                }
            } else {
                Text("范围池：由交易所上市范围决定", fontSize = 11.sp)
            }
        }
    }
}

private fun describeSize(pool: StockPool): String =
    if (pool.kind == PoolKind.CUSTOM) "共 ${pool.symbols.size} 只" else "全市场范围"

