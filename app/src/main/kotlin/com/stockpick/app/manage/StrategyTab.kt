package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.tail.TailManageSection
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.ManageDefaults
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.manage.model.StrategyParamSchema

/**
 * 策略管理：按五类分组，内置可停用不可删，新建/编辑时每个参数一个输入框。
 *
 * 五类之后单列「尾盘战法」：它是独立战法（自带扫描与次日处置窗口），
 * 不参与五类合并，但作为一条策略条目出现在这里——可启用/停用、可被股票池绑定、
 * 可立即扫描并查看逐票结论，与选股页共用同一份落盘结果。
 *
 * [openTailResults] 为 true 时（通知点开）进入本页直接弹尾盘结果，弹完调 [onTailResultsShown] 清标记。
 */
@Suppress("LongMethod", "LongParameterList") // 五类分组 + 尾盘分组 + 三个弹窗入口；尾盘结果的直达标记与其消费回调是通知链路的两个入参
@Composable
fun StrategyTab(
    ctx: ManagerContext,
    snapshot: ManageSnapshot,
    openTailResults: Boolean = false,
    onTailResultsShown: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<StrategyCategory?>(null) }
    var editing by remember { mutableStateOf<StrategyItem?>(null) }
    var deleting by remember { mutableStateOf<StrategyItem?>(null) }
    val tailItem = snapshot.strategies.firstOrNull { it.category == StrategyCategory.TAIL }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionHeader(
            "策略管理",
            "五类按顺序参与运行：选股 → 条件筛选 → 打分排序（含买入/卖出信号）；点策略名称进编辑弹窗，右侧开关直接启用/停用，改完重跑即生效。" +
                "尾盘战法单列在最后：可启用/停用、可被股票池绑定（绑定只做标记，不缩小扫描范围），" +
                "参数与定时在卡片里配。",
        )
        StrategyCategory.entries.filter { it.inCombined }.forEach { category ->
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
        TailManageSection(
            deps = ctx.tail,
            strategy = tailItem,
            onToggleStrategy = { enabled ->
                val id = tailItem?.id ?: ManageDefaults.STRATEGY_TAIL
                ctx.run(scope) { ctx.repository.setStrategyEnabled(id, enabled) }
            },
            openResults = openTailResults,
            onResultsOpened = onTailResultsShown,
        )
    }

    adding?.let { category ->
        StrategyDialog(
            title = "新增${category.label}",
            category = category,
            draft = StrategyDraft("", StrategyParamSchema.defaults(category)),
            onConfirm = { draft ->
                adding = null
                ctx.run(scope) {
                    ctx.repository.createStrategy(category, draft.name, draft.params, draft.symbols)
                }
            },
            onDismiss = { adding = null },
            hint = category.hint(),
        )
    }
    editing?.let { item ->
        StrategyDialog(
            title = "编辑${item.category.label}",
            category = item.category,
            draft = StrategyDraft(item.name, item.params, item.symbols),
            onConfirm = { draft ->
                editing = null
                ctx.run(scope) {
                    ctx.repository.updateStrategy(item.id, draft.name, draft.params, draft.symbols)
                }
            },
            onDismiss = { editing = null },
            hint = item.category.hint(),
            onDelete = if (item.builtIn) {
                null
            } else {
                {
                    editing = null
                    deleting = item
                }
            },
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
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = category.label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "  ${items.count { it.enabled }}/${items.size} 启用",
                    fontSize = 10.sp,
                    color = StockColors.SubText,
                    modifier = Modifier.weight(1f),
                )
                SmallAction("+ 新增") { actions.onAdd() }
            }
            Column(verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
                items.forEach { item -> StrategyCard(item, actions) }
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
 * 弹窗底部的补充说明。
 *
 * 键名已经作为每个输入框的标签列出来了，所以这里不再重复列表，只留输入框表达不了的口径：
 * 空值等价于关闭该条件、筛选数据取自哪里、缺失怎么算。
 */
private fun StrategyCategory.hint(): String? = if (this == StrategyCategory.FILTER) {
    "留空 = 该条件不启用。换手率 / PE / PB 取自本地行情档案，档案缺这几个字段时按不通过处理。"
} else {
    null
}

/** 同一类内策略条目之间的间距：卡片自己已有一行内边距，这里只留一条细缝。 */
private val ITEM_GAP = 4.dp


