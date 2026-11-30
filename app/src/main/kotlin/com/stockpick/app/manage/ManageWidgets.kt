package com.stockpick.app.manage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StrategyItem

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

@Suppress("LongParameterList") // 弹窗固有三件套：标题、草稿、确认/取消
@Composable
fun StrategyDialog(
    title: String,
    draft: StrategyDraft,
    onConfirm: (StrategyDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(draft.name) }
    var paramsText by remember { mutableStateOf(paramsToText(draft.params)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("策略名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = paramsText,
                    onValueChange = { paramsText = it },
                    label = { Text("参数（每行 键=值）") },
                    minLines = MULTILINE_MIN,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(StrategyDraft(name, parseParams(paramsText))) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 股票池草稿：名称 + 类型 + 代码文本（内置范围池不需要代码）。 */
data class PoolDraft(val name: String, val kind: PoolKind, val symbols: String)

@Suppress("LongParameterList") // 同上：标题、草稿、确认/取消
@Composable
fun PoolDialog(title: String, draft: PoolDraft, onConfirm: (PoolDraft) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(draft.name) }
    var symbols by remember { mutableStateOf(draft.symbols) }
    var kind by remember { mutableStateOf(draft.kind) }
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
                KindChips(selected = kind, onSelect = { kind = it })
                if (kind == PoolKind.CUSTOM) {
                    OutlinedTextField(
                        value = symbols,
                        onValueChange = { symbols = it },
                        label = { Text("股票代码（逗号或换行分隔）") },
                        minLines = MULTILINE_MIN,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(PoolDraft(name, kind, symbols)) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun KindChips(selected: PoolKind, onSelect: (PoolKind) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PoolKind.entries.forEach { kind ->
            FilterChip(
                selected = kind == selected,
                onClick = { onSelect(kind) },
                label = { Text(kind.label()) },
            )
        }
    }
}

fun PoolKind.label(): String = when (this) {
    PoolKind.ALL_A -> "全 A 股"
    PoolKind.SZ_ONLY -> "深市范围"
    PoolKind.CUSTOM -> "自选代码"
}

/** 区块标题：左侧红竖条 + 标题 + 灰色说明，与行情页的分区保持一致。 */
@Composable
fun SectionHeader(title: String, subtitle: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(
            text = " ",
            modifier = Modifier
                .size(width = 3.dp, height = 14.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(StockColors.Accent),
            fontSize = 1.sp,
        )
        Column(modifier = Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = StockColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            subtitle?.let { Text(it, color = StockColors.SubText, fontSize = 11.sp) }
        }
    }
}

/** 策略行上的动作集合：开关、编辑、删除、在该分类下新增。 */
class StrategyActions(
    val onToggle: (StrategyItem, Boolean) -> Unit,
    val onEdit: (StrategyItem) -> Unit,
    val onDelete: (StrategyItem) -> Unit,
    val onAdd: () -> Unit,
)

@Composable
fun StrategyCard(item: StrategyItem, actions: StrategyActions) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = StockColors.Card),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = item.name + if (item.builtIn) "  · 内置" else "",
                color = StockColors.Text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = paramsToText(item.params).replace('\n', ' '),
                color = StockColors.SubText,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            RowActions(
                enabled = item.enabled,
                onToggle = { actions.onToggle(item, it) },
                onEdit = { actions.onEdit(item) },
                onDelete = { actions.onDelete(item) },
                deletable = !item.builtIn,
            )
        }
    }
}

@Suppress("LongParameterList") // 行内动作随策略/池字段一起传递，拆成对象反而更难读
@Composable
fun RowActions(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    deletable: Boolean = true,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = enabled, onCheckedChange = onToggle)
        Text("启用", fontSize = 11.sp)
        TextButton(onClick = onEdit) { Text("编辑") }
        if (deletable) TextButton(onClick = onDelete) { Text("删除") }
    }
}

fun paramsToText(params: Map<String, String>): String =
    params.entries.joinToString("\n") { "${it.key}=${it.value}" }

fun parseParams(text: String): Map<String, String> = text.lines()
    .mapNotNull { line ->
        val index = line.indexOf('=')
        if (index <= 0) return@mapNotNull null
        line.take(index).trim() to line.substring(index + 1).trim()
    }
    .filter { (key, value) -> key.isNotEmpty() && value.isNotEmpty() }
    .toMap()

private const val MULTILINE_MIN = 3



