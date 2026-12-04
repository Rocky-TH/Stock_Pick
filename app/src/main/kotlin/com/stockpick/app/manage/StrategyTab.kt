package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem

/** 策略管理：按四类分组，内置可停用不可删，新建/编辑改参数键值。 */
@Suppress("LongMethod") // 同类组合清单：四类分组 + 两个弹窗入口
@Composable
fun StrategyTab(ctx: ManagerContext, snapshot: ManageSnapshot) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<StrategyCategory?>(null) }
    var editing by remember { mutableStateOf<StrategyItem?>(null) }
    var deleting by remember { mutableStateOf<StrategyItem?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader(
            "策略管理",
            "五类策略按顺序参与运行：选股命中后再过条件筛选，最后按启用的打分策略（四因子加权或突破强度）定得分与排序，改完重跑即生效",
        )
        StrategyCategory.entries.forEach { category ->
            val items = snapshot.strategies.filter { it.category == category }
            StrategyCategoryBlock(
                category = category,
                items = items,
                actions = StrategyActions(
                    onToggle = { item, enabled ->
                        ctx.run(scope) { ctx.repository.setStrategyEnabled(item.id, enabled) }
                    },
                    onEdit = { item -> editing = item },
                    onDelete = { item -> deleting = item },
                    onAdd = { adding = category },
                ),
            )
        }
    }

    adding?.let { category ->
        StrategyDialog(
            title = "新增${category.label}",
            draft = StrategyDraft("", emptyMap()),
            onConfirm = { draft ->
                adding = null
                ctx.run(scope) { ctx.repository.createStrategy(category, draft.name, draft.params) }
            },
            onDismiss = { adding = null },
            hint = category.hint(),
        )
    }
    editing?.let { item ->
        StrategyDialog(
            title = "编辑${item.category.label}",
            draft = StrategyDraft(item.name, item.params),
            onConfirm = { draft ->
                editing = null
                ctx.run(scope) { ctx.repository.updateStrategy(item.id, draft.name, draft.params) }
            },
            onDismiss = { editing = null },
            hint = item.category.hint(),
        )
    }
    deleting?.let { item ->
        ConfirmDialog(
            title = "删除策略",
            message = "将删除「${item.name}」（${item.category.label}）。此操作不可撤销，确定吗？",
            confirmLabel = "删除",
            onConfirm = {
                deleting = null
                ctx.run(scope) { ctx.repository.deleteStrategy(item.id) }
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun StrategyCategoryBlock(
    category: StrategyCategory,
    items: List<StrategyItem>,
    actions: StrategyActions,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${category.label}（${items.count { it.enabled }}/${items.size} 启用）", fontSize = 13.sp)
            items.forEach { item ->
                StrategyRowRow(item, actions)
            }
            androidx.compose.material3.TextButton(onClick = actions.onAdd) {
                Text("+ 新增${category.label}")
            }
        }
    }
}

@Composable
private fun StrategyRowRow(item: StrategyItem, actions: StrategyActions) {
    StrategyCard(
        item = item,
        actions = StrategyActions(
            onToggle = { _, enabled -> actions.onToggle(item, enabled) },
            onEdit = { actions.onEdit(item) },
            onDelete = { actions.onDelete(item) },
            onAdd = actions.onAdd,
        ),
    )
}

/**
 * 编辑弹窗里的键提示。
 *
 * 条件筛选的键最多、最容易记错，直接列出来；其他类别参数少，弹窗保持干净。
 */
private fun StrategyCategory.hint(): String? = if (this == StrategyCategory.FILTER) {
    "可用键：成交额下限(亿) / 成交额上限(亿) / 涨幅下限 / 涨幅上限 / 量比下限 / 回撤上限 / " +
        "换手率下限 / 换手率上限 / PE下限 / PE上限 / PB下限 / PB上限 / 均线多头(是|否)。" +
        "0 或不填 = 该条件不启用；换手率/PE/PB 取自本地行情档案，缺失按不通过处理。"
} else {
    null
}


