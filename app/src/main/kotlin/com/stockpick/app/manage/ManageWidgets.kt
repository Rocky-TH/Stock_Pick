package com.stockpick.app.manage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.ParamField
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.manage.model.StrategyScope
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

/**
 * 策略草稿：名称 + 参数键值 + 适用股票。
 *
 * [symbols] 为空表示对所有股票生效（原行为）；非空表示只对这几只票生效，
 * 同类里的全局策略对这这几只票让位——这是「不同股票用不同策略/参数」的入口。
 */
data class StrategyDraft(
    val name: String,
    val params: Map<String, String>,
    val symbols: List<String> = emptyList(),
)

/**
 * 策略编辑弹窗：名称 + 每个参数一个输入框 +（自定义策略）底部删除入口。
 *
 * 参数清单来自 [StrategyParamSchema]，不再让用户手写「键=值」——
 * 键名写错是之前最容易出现的失效方式（改了参数引擎读不到，界面上却看不出来）。
 * 草稿里 schema 没覆盖的键也会补成输入框，保证老数据编辑一次不会丢。
 * 卡片上不再有独立的编辑/删除按钮，两个动作都从这里进。
 */
@Suppress("LongParameterList") // 弹窗固有三件套：标题、类别（决定参数清单）、草稿 + 三个回调
@Composable
fun StrategyDialog(
    title: String,
    category: StrategyCategory,
    draft: StrategyDraft,
    onConfirm: (StrategyDraft) -> Unit,
    onDismiss: () -> Unit,
    /** 类别层面的补充说明（如条件筛选的「缺失按不通过处理」）。 */
    hint: String? = null,
    /** 非空时在弹窗底部给出删除入口；内置策略传 null（不可删）。 */
    onDelete: (() -> Unit)? = null,
) {
    val form = remember(category, draft) {
        StrategyFormState(draft.name, StrategyParamSchema.rows(category, draft.params), draft.symbols)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { StrategyForm(form, hint, onDelete) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        StrategyDraft(
                            name = form.name,
                            params = StrategyParamSchema.collect(form.rows, form.values),
                            symbols = parseSymbols(form.symbols),
                        ),
                    )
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
private class StrategyFormState(
    initialName: String,
    val rows: List<Pair<ParamField, String>>,
    initialSymbols: List<String> = emptyList(),
) {
    var name by mutableStateOf(initialName)

    /** 适用股票：逗号分隔的自由文本，保存时再规范化。 */
    var symbols by mutableStateOf(initialSymbols.joinToString(","))

    val values: MutableMap<String, String> = mutableStateMapOf<String, String>().apply {
        rows.forEach { (field, value) -> put(field.key, value) }
    }
}

/** 弹窗正文：名称 + 参数输入框列表（超出高度在框内滚动）+ 类别说明 + 删除入口。 */
@Composable
private fun StrategyForm(form: StrategyFormState, hint: String?, onDelete: (() -> Unit)?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = form.name,
            onValueChange = { form.name = it },
            label = { Text("策略名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ScopeField(form)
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
        onDelete?.let { delete ->
            Text(
                text = "删除这条策略",
                color = StockColors.Up,
                fontSize = MGT_TITLE_FONT.sp,
                modifier = Modifier.clickable(onClick = delete).padding(vertical = 2.dp),
            )
        }
    }
}

/** 适用股票输入框：留空即对所有股票生效，填了就只对这几只票生效。 */
@Composable
private fun ScopeField(form: StrategyFormState) {
    OutlinedTextField(
        value = form.symbols,
        onValueChange = { form.symbols = it },
        label = { Text("适用股票（留空 = 全部）") },
        placeholder = { Text("如 002281.SZ,600498.SH") },
        singleLine = true,
        textStyle = TextStyle(fontSize = 13.sp),
        modifier = Modifier.fillMaxWidth(),
    )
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

/**
 * 把「002281.SZ, 600498.SH」这类输入拆成代码清单。
 *
 * 半角/全角逗号、分号、空格都当分隔符——手机上输入法随时会切换标点，
 * 因为一个全角逗号就把整串当无效输入太苛刻。校验（6 位 + 后缀）留给仓库，
 * 界面这层只负责切开。
 */
internal fun parseSymbols(raw: String): List<String> = raw
    .split(',', '，', ';', '；', ' ', '\n')
    .map { it.trim().uppercase() }
    .filter { it.isNotEmpty() }
    .distinct()

/** 卡片上的适用范围说明：「适用 002281.SZ · 同类全局对它让位」。文案规则在 domain，界面只补后半句。 */
internal fun StrategyItem.scopeText(): String {
    val scope = StrategyScope.scopeText(this)
    return if (scope.isEmpty()) "" else "$scope · 同类全局对它让位"
}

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
 * 策略卡片：只有一行「名称 + 启用状态 + 开关」。
 *
 * 点名称整块进编辑弹窗——名称、参数、参数摘要、编辑按钮原先挤在两行里，
 * 一屏读不完「哪几条开着」。收起这一行后，五类十几条策略能一屏看完，
 * 要改就在弹窗里改，删除也挪进弹窗（内置策略不给删）。
 *
 * 行高按 [STRATEGY_ROW_MIN] 撑足：一行只装三项之后如果还沿用 42dp，
 * 白卡片会挤成"表格线"，读起来比两行版更累。开关视觉按 [SWITCH_SCALE] 收小
 * （只缩绘制、不动布局，触控区域仍是原来那 52×32）。
 */
@Composable
fun StrategyCard(item: StrategyItem, actions: StrategyActions) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = STRATEGY_ROW_MIN)
                .padding(start = 12.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StrategyTitle(item, actions, Modifier.weight(1f))
            Text(
                text = if (item.enabled) "启用" else "停用",
                color = if (item.enabled) StockColors.Accent else StockColors.SubText,
                fontSize = MGT_NOTE_FONT.sp,
            )
            StrategySwitch(item.enabled) { actions.onToggle(item, it) }
        }
    }
}

/**
 * 卡片左侧的名称区：策略名（带「内置」标记）+ 可选的适用范围灰字。
 *
 * 适用范围只有个股专属策略才有；普通策略仍然一行显示，不凭空多出一行。
 */
@Composable
private fun StrategyTitle(item: StrategyItem, actions: StrategyActions, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clickable { actions.onEdit(item) }
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = item.name + if (item.builtIn) " · 内置" else "",
            color = StockColors.Text,
            fontSize = ROW_TITLE_FONT.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val scope = item.scopeText()
        if (scope.isNotEmpty()) {
            Text(
                text = scope,
                color = StockColors.SubText,
                fontSize = MGT_NOTE_FONT.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 启用开关：固定占位 + 视觉缩放，保证逐行右边缘对齐且不撑宽卡片。 */
@Composable
private fun StrategySwitch(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    Box(
        modifier = Modifier.width(SWITCH_BOX).padding(start = 4.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier
                .heightIn(max = SWITCH_HEIGHT)
                .graphicsLayer {
                    scaleX = SWITCH_SCALE
                    scaleY = SWITCH_SCALE
                },
        )
    }
}

private const val MULTILINE_MIN = 3
private const val ROW_TITLE_FONT = 12
private val SWITCH_HEIGHT = 32.dp

/** 策略条目最小行高：一行只装三项后仍要留出呼吸，52dp 与行情列表同一把尺子。 */
private val STRATEGY_ROW_MIN = 52.dp

/** 开关视觉缩放：只缩绘制不动布局，触控区域保持原尺寸。 */
private const val SWITCH_SCALE = 0.82f

/** 缩放后开关的布局占位，避免 Row 仍按 52dp 原尺寸留白。 */
private val SWITCH_BOX = 46.dp

/** 参数列表最多占这么高，再多就在弹窗里滚动，避免把确认按钮顶出屏幕。 */
private val PARAM_AREA_MAX = 300.dp

/** 左侧标签列宽：键名最长是「成交额下限(亿)」，再窄就换行了。 */
private val PARAM_LABEL_WIDTH = 96.dp
