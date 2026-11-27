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
import androidx.compose.runtime.LaunchedEffect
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
import com.stockpick.core.common.Outcome
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.coroutines.launch

/** 内置池的成分快照：数量 + 前几只样本 + 错误。 */
private data class UniverseView(
    val loading: Boolean = false,
    val count: Int = 0,
    val sample: String = "",
    val error: String? = null,
)

/** 股票池行上的三个动作，打包传入避免参数膨胀。 */
private class PoolActions(
    val onRename: () -> Unit,
    val onSymbols: () -> Unit,
    val onDelete: () -> Unit,
)

@Suppress("LongMethod") // Compose 组合清单：池列表 + 四个弹窗入口，拆分会打断同一份状态
@Composable
fun PoolTab(ctx: ManagerContext, snapshot: ManageSnapshot) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<StockPool?>(null) }
    var editing by remember { mutableStateOf<StockPool?>(null) }
    var deleting by remember { mutableStateOf<StockPool?>(null) }
    var universes by remember { mutableStateOf<Map<UniverseScope, UniverseView>>(emptyMap()) }

    suspend fun loadUniverse(target: UniverseScope, force: Boolean) {
        universes = universes + (target to (universes[target] ?: UniverseView()).copy(loading = true, error = null))
        val result = ctx.universe.list(target, force)
        universes = universes + (target to when (result) {
            is Outcome.Failure -> (universes[target] ?: UniverseView())
                .copy(loading = false, error = result.error.toString())
            is Outcome.Success -> UniverseView(
                loading = false,
                count = result.data.size,
                sample = result.data.take(SAMPLE_SIZE).joinToString("、") { "${it.symbol} ${it.name}" },
            )
        })
    }

    LaunchedEffect(Unit) {
        listOf(UniverseScope.ALL_A, UniverseScope.SZSE).forEach { target ->
            if (universes[target] == null) loadUniverse(target, false)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader("股票池", "两个内置范围池 + 自选池；内置池成分取自交易所全市场清单，只读")
        snapshot.pools.forEach { pool ->
            PoolRow(
                pool = pool,
                actions = PoolActions(
                    onRename = { renaming = pool },
                    onSymbols = { editing = pool },
                    onDelete = { deleting = pool },
                ),
                universe = pool.scope()?.let { universes[it] },
                onSync = { pool.scope()?.let { target -> scope.launch { loadUniverse(target, true) } } },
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
}

@Suppress("LongParameterList") // 池行需要同时展示配置、成分与同步动作
@Composable
private fun PoolRow(pool: StockPool, actions: PoolActions, universe: UniverseView?, onSync: () -> Unit) {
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
                UniverseBody(universe, onSync)
            }
        }
    }
}

@Composable
private fun UniverseBody(universe: UniverseView?, onSync: () -> Unit) {
    val text = when {
        universe == null -> "成分：准备同步…"
        universe.loading -> "成分：同步中…（首次约几十页）"
        universe.error != null -> "成分：同步失败 ${universe.error}"
        else -> "成分：共 ${universe.count} 只 | ${universe.sample}"
    }
    Text(text, fontSize = 11.sp)
    Text("范围由交易所上市范围决定，只读", fontSize = 11.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onSync) { Text("刷新成分") }
    }
}

private fun StockPool.scope(): UniverseScope? = when (kind) {
    PoolKind.ALL_A -> UniverseScope.ALL_A
    PoolKind.SZ_ONLY -> UniverseScope.SZSE
    PoolKind.CUSTOM -> null
}

private fun describeSize(pool: StockPool): String = when (pool.kind) {
    PoolKind.ALL_A -> "沪市 + 深市"
    PoolKind.SZ_ONLY -> "深主板 + 创业板"
    PoolKind.CUSTOM -> "共 ${pool.symbols.size} 只"
}

private const val SAMPLE_SIZE = 3
