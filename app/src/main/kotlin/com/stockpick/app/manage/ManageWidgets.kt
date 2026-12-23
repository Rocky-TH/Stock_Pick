package com.stockpick.app.manage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.ParamField
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.manage.model.StrategyParamSchema

/** 单行/多行文本弹窗的入参：标题、初始值、占位提示、是否多行。 */
data class InputSpec(
    val title: String,
    val initial: String = "",
    val hint: String = "",
    val multiline: Boolean = false,
)

@Composable
fun TextInputDialog(spec: InputSpec, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(spec.initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(spec.hint.ifBlank { "内容" }) },
                singleLine = !spec.multiline,
                minLines = if (spec.multiline) MULTILINE_MIN else 1,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(value) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 删除类操作的二次确认：误触代价是数据丢失，必须显式确认。 */
@Suppress("LongParameterList") // 确认弹窗固定五项：标题、正文、确认文案、确认/取消回调
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "确定",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 策略草稿：名称 + 参数键值。 */
data class StrategyDraft(val name: String, val params: Map<String, String>)

/**
 * 策略编辑弹窗：名称 + 每个参数一个输入框。
 *
 * 参数清单来自 [StrategyParamSchema]，不再让用户手写「键=值」——
 * 键名写错是之前最容易出现的失效方式（改了参数引擎读不到，界面上却看不出来）。
 * 草稿里 schema 没覆盖的键也会补成输入框，保证老数据编辑一次不会丢。
 */
@Suppress("LongParameterList") // 弹窗固有三件套：标题、类别（决定参数清单）、草稿 + 确认/取消
@Composable
fun StrategyDialog(
    title: String,
    category: StrategyCategory,
    draft: StrategyDraft,
    onConfirm: (StrategyDraft) -> Unit,
    onDismiss: () -> Unit,
    /** 类别层面的补充说明（如条件筛选的「缺失按不通过处理」）。 */
    hint: String? = null,
) {
    val form = remember(category, draft) {
        StrategyFormState(draft.name, StrategyParamSchema.rows(category, draft.params))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { StrategyForm(form, hint) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(StrategyDraft(form.name, StrategyParamSchema.collect(form.rows, form.values)))
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 弹窗内的可变状态：名称 + 每个参数一个输入值。
 *
 * 参数清单与值分开放，是为了「键固定、值可编辑」——输入框只改值，
 * 保存时按清单顺序一次性收集，不会因为某个框被清空就丢掉这个键的结构。
 */
@Stable
private class StrategyFormState(initialName: String, val rows: List<Pair<ParamField, String>>) {
    var name by mutableStateOf(initialName)

    val values: MutableMap<String, String> = mutableStateMapOf<String, String>().apply {
        rows.forEach { (field, value) -> put(field.key, value) }
    }
}

/** 弹窗正文：名称 + 参数输入框列表（超出高度在框内滚动）+ 类别说明。 */
@Composable
private fun StrategyForm(form: StrategyFormState, hint: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = form.name,
            onValueChange = { form.name = it },
            label = { Text("策略名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = PARAM_AREA_MAX)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            form.rows.forEach { (field, _) ->
                ParamRow(field, form.values[field.key].orEmpty()) { form.values[field.key] = it }
            }
        }
        hint?.let {
            Text(it, fontSize = 11.sp, color = StockColors.SubText, lineHeight = 16.sp)
        }
    }
}

/** 一行参数：左侧「键(单位) + 灰字说明」，右侧单行输入框。 */
@Composable
private fun ParamRow(field: ParamField, value: String, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.width(PARAM_LABEL_WIDTH)) {
            Text(
                text = field.label,
                color = StockColors.Text,
                fontSize = 11.sp,
                maxLines = 1,
            )
            if (field.hint.isNotBlank()) {
                Text(field.hint, color = StockColors.SubText, fontSize = 9.sp, maxLines = 1)
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp),
            modifier = Modifier.weight(1f),
        )
    }
}

/** 股票池草稿：名称 + 类型 + 代码文本（新建一律是自选池，代码可留空后续搜索添加）。 */
data class PoolDraft(val name: String, val kind: PoolKind, val symbols: String)

@Suppress("LongParameterList") // 同上：标题、草稿、确认/取消
@Composable
fun PoolDialog(title: String, draft: PoolDraft, onConfirm: (PoolDraft) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(draft.name) }
    var symbols by remember { mutableStateOf(draft.symbols) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("股票池名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = symbols,
                    onValueChange = { symbols = it },
                    label = { Text("初始代码（可留空，稍后搜索添加）") },
                    minLines = MULTILINE_MIN,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(PoolDraft(name, PoolKind.CUSTOM, symbols)) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

fun PoolKind.label(): String = when (this) {
    PoolKind.ALL_A -> "全 A 股"
    PoolKind.SZ_ONLY -> "深市范围"
    PoolKind.CUSTOM -> "自选代码"
}

/** 策略行上的动作集合：开关、编辑、删除、在该分类下新增。 */
class StrategyActions(
    val onToggle: (StrategyItem, Boolean) -> Unit,
    val onEdit: (StrategyItem) -> Unit,
    val onDelete: (StrategyItem) -> Unit,
    val onAdd: () -> Unit,
)

/**
 * 策略卡片：默认只一行「名称 + 启用开关」，参数摘要与编辑/删除收在「参数 ▾」后面。
 *
 * 一屏能看到更多条策略，判断"哪几条开着"不用逐张卡片读参数。
 */
@Composable
fun StrategyCard(item: StrategyItem, actions: StrategyActions) {
    var open by remember(item.id, item.params) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            StrategyCardHead(item) { actions.onToggle(item, it) }
            StrategyCardLine(
                item = item,
                open = open,
                onToggleParams = { open = !open },
                onEdit = { actions.onEdit(item) },
                onDelete = { actions.onDelete(item) },
            )
            if (open) {
                Text(
                    text = paramsToText(item.category, item.params),
                    color = StockColors.SubText,
                    fontSize = MGT_NOTE_FONT.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = MGT_NOTE_LINE.sp,
                )
            }
        }
    }
}

/** 卡片首行：名称 + 启用状态 + 开关。 */
@Composable
private fun StrategyCardHead(item: StrategyItem, onToggle: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = item.name + if (item.builtIn) " · 内置" else "",
            color = StockColors.Text,
            fontSize = ROW_TITLE_FONT.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (item.enabled) "启用" else "停用",
            color = if (item.enabled) StockColors.Accent else StockColors.SubText,
            fontSize = MGT_NOTE_FONT.sp,
        )
        Switch(
            checked = item.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(start = 2.dp).heightIn(max = SWITCH_HEIGHT),
        )
    }
}

/** 卡片次行：参数折叠入口 + 两项摘要 + 编辑/删除。 */
@Suppress("LongParameterList") // 策略项 + 三个动作，都是这一行直接要用的
@Composable
private fun StrategyCardLine(
    item: StrategyItem,
    open: Boolean,
    onToggleParams: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (open) "▴ 参数" else "▾ 参数",
            color = StockColors.Accent,
            fontSize = MGT_NOTE_FONT.sp,
            modifier = Modifier.clickable(onClick = onToggleParams).padding(vertical = 2.dp),
        )
        Text(
            text = "  ·  ${paramsBrief(item.category, item.params)}",
            color = StockColors.SubText,
            fontSize = MGT_NOTE_FONT.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        SmallAction("编辑", onClick = onEdit)
        if (!item.builtIn) SmallAction("删除", onClick = onDelete)
    }
}

/** 卡片上的参数摘要：把历史别名换回规范键名，别在卡片上露出 `turnover` 这类内部写法。 */
fun paramsToText(category: StrategyCategory, params: Map<String, String>): String {
    val named = StrategyParamSchema.canonicalNames(category, params)
    return named.entries.joinToString("\n") { "${it.key}=${it.value}" }
}

/** 摘要一行：只取前两项，够判断"这条策略的核心阈值"。 */
private fun paramsBrief(category: StrategyCategory, params: Map<String, String>): String {
    val named = StrategyParamSchema.canonicalNames(category, params)
    return named.entries.take(BRIEF_ITEMS).joinToString(" ") { "${it.key}=${it.value}" } +
        if (named.size > BRIEF_ITEMS) " …" else ""
}

private const val MULTILINE_MIN = 3
private const val BRIEF_ITEMS = 2
private const val ROW_TITLE_FONT = 12
private val SWITCH_HEIGHT = 32.dp

/** 参数列表最多占这么高，再多就在弹窗里滚动，避免把确认按钮顶出屏幕。 */
private val PARAM_AREA_MAX = 300.dp

/** 左侧标签列宽：键名最长是「成交额下限(亿)」，再窄就换行了。 */
private val PARAM_LABEL_WIDTH = 96.dp
