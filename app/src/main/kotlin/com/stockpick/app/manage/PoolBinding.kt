package com.stockpick.app.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyCategory
import com.stockpick.domain.manage.model.StrategyItem
import java.util.Locale

private const val ROW_FONT = 13
private const val NOTE_FONT = 11
private const val INDENT = 8

/**
 * 池绑定策略：勾哪些，这个池就只按这几条跑。
 *
 * 空选等于「跟随全局」——这是升级前的唯一行为，所以老池不受影响；
 * 一旦勾选，同类里没勾的策略对这个池**完全不参与**（连逐条判定也不列），
 * 避免"页面上列了 6 条、实际只有 3 条在这个池生效"的错觉。
 */
@Suppress("LongParameterList", "LongMethod") // 池 + 三样回调必需；弹窗是"说明 → 计数 → 分类勾选"的整段
@Composable
internal fun PoolStrategyDialog(
    pool: StockPool,
    strategies: List<StrategyItem>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember(pool.id) { mutableStateOf(pool.strategyIds.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("「${pool.name}」绑定策略") },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    text = "不勾 = 跟随全局（按管理页各类的启用状态跑）。勾选后这个池只按勾中的策略评分与出信号，" +
                        "同类其他策略在这个池不参与。勾「尾盘战法」只表示这个池也想按尾盘口径看，" +
                        "不改变五类归属，也不影响定时扫描范围（默认扫全部自选池）。",
                    color = StockColors.SubText,
                    fontSize = NOTE_FONT.sp,
                    lineHeight = 15.sp,
                )
                Text(
                    text = "已选 ${picked.size} / ${StockPool.BIND_LIMIT} 条" + if (picked.isEmpty()) " · 跟随全局" else "",
                    color = StockColors.Accent,
                    fontSize = NOTE_FONT.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
                StrategyCategory.entries.forEach { category ->
                    CategoryBlock(
                        category = category,
                        items = strategies.filter { it.category == category },
                        picked = picked,
                        onToggle = { id -> picked = toggle(picked, id) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(strategies.map { it.id }.filter { it in picked }) }) {
                Text("保存", fontSize = ROW_FONT.sp)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onSave(emptyList()) }) { Text("跟随全局", fontSize = NOTE_FONT.sp) }
                TextButton(onClick = onDismiss) { Text("关闭", fontSize = NOTE_FONT.sp) }
            }
        },
    )
}

/** 一类策略一小块：类别标题 + 逐条勾选。空类别整块不出现，列表才不会被空标题撑长。 */
@Suppress("LongParameterList") // 类别、该类条目、已选集合、勾选回调，四项缺一不可
@Composable
private fun CategoryBlock(
    category: StrategyCategory,
    items: List<StrategyItem>,
    picked: Set<String>,
    onToggle: (String) -> Unit,
) {
    if (items.isEmpty()) return
    Text(
        text = category.label,
        color = StockColors.SubText,
        fontSize = NOTE_FONT.sp,
        modifier = Modifier.padding(top = INDENT.dp, bottom = 2.dp),
    )
    items.forEach { item ->
        val checked = item.id in picked
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggle(item.id) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggle(item.id) })
            Text(
                text = item.name,
                color = StockColors.Text,
                fontSize = ROW_FONT.sp,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = when {
                    !item.enabled -> "全局停用"
                    checked -> "本池启用"
                    else -> "全局启用"
                },
                color = if (!item.enabled) StockColors.SubText else StockColors.Accent,
                fontSize = NOTE_FONT.sp,
            )
        }
    }
}

/** 勾选上限：达到 [StockPool.BIND_LIMIT] 后不再新增，只允许取消。 */
private fun toggle(picked: Set<String>, id: String): Set<String> = when {
    id in picked -> picked - id
    picked.size >= StockPool.BIND_LIMIT -> picked
    else -> picked + id
}

/** 已选条数的一行说明，池卡片与设置弹窗共用。 */
internal fun boundCountText(pool: StockPool): String =
    if (pool.strategyIds.isEmpty()) "跟随全局" else String.format(Locale.CHINA, "绑定 %d 条", pool.strategyIds.size)
