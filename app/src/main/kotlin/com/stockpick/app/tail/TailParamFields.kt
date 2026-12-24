package com.stockpick.app.tail

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.ui.ExpandHint
import com.stockpick.core.designsystem.StockColors

/**
 * 尾盘参数区：四组折叠输入框 + 保存。
 *
 * 单独成文件是为了让 `TailScreen.kt` 的函数数量守在 detekt 的「每文件 15 个」以内，
 * 同时参数区本身是纯展示 + 回调，和取数/排程没有耦合。
 */

/** 四组参数，默认全收起；每组展开后是紧凑输入框 + 一个保存按钮。 */
@Suppress("LongParameterList") // 三组回调（改值/展开/保存）各管一件事，合并成接口反而多一层跳转
@Composable
internal fun TailParamsBlock(
    state: TailParamState,
    onEdit: (String, String) -> Unit,
    onGroup: (String) -> Unit,
    onSaveParams: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = PAD_H.dp, vertical = SPACER.dp)) {
        Text(
            "策略参数（改动后点保存）",
            color = StockColors.Text,
            fontSize = FONT_TITLE.sp,
            fontWeight = FontWeight.SemiBold,
        )
        TailParamGroup("选股", TailConfig.PICK_KEYS, state, onEdit, onGroup)
        TailParamGroup("评分", TailConfig.SCORE_KEYS, state, onEdit, onGroup)
        TailParamGroup("买入", TailConfig.BUY_KEYS, state, onEdit, onGroup)
        TailParamGroup("卖出", TailConfig.SELL_KEYS, state, onEdit, onGroup)
        Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.End) {
            TailAction("保存参数", onSaveParams)
        }
    }
}

/** 一组参数的状态：展开的是哪一组 + 当前编辑值。 */
internal data class TailParamState(
    val openGroup: String?,
    val editing: Map<String, String>,
)

@Suppress("LongParameterList") // 标题/键列表/状态/两个回调：展开与改值天然是两个动作
@Composable
internal fun TailParamGroup(
    title: String,
    keys: List<String>,
    state: TailParamState,
    onEdit: (String, String) -> Unit,
    onGroup: (String) -> Unit,
) {
    val open = state.openGroup == title
    Column(modifier = Modifier.fillMaxWidth().padding(top = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = StockColors.Text, fontSize = FONT_BODY.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Text(
                text = keys.take(2).joinToString(" ") { "$it ${state.editing[it].orEmpty()}" },
                color = StockColors.SubText,
                fontSize = FONT_SMALL.sp,
            )
            Spacer(Modifier.weight(1f))
            ExpandHint(open, "调整", onClick = { onGroup(title) })
        }
        if (open) {
            keys.forEach { key ->
                ParamField(key, state.editing[key].orEmpty()) { onEdit(key, it) }
            }
        }
    }
}

/**
 * 单个参数输入框：左边标签、右边紧凑输入框，一行一个。
 *
 * 不用 Material 的 `OutlinedTextField`：它的最小高度是 56dp 且标签要上浮，一屏只能放 6 个字段；
 * 这里改用 `BasicTextField` + 自定义边框，行高 34dp，同屏能看十几个字段。
 */
@Composable
internal fun ParamField(key: String, value: String, onValue: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = key,
            color = StockColors.SubText,
            fontSize = FONT_SMALL.sp,
            modifier = Modifier.width(LABEL_W.dp),
        )
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = TextStyle(fontSize = FONT_BODY.sp, color = StockColors.Text),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            cursorBrush = SolidColor(StockColors.Accent),
            modifier = Modifier
                .weight(1f)
                .height(FIELD_H.dp)
                .border(0.5.dp, StockColors.Divider, RoundedCornerShape(3.dp))
                .padding(horizontal = 6.dp),
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) { inner() }
            },
        )
    }
}

/** 行内动作文字：比 Button 矮，一排放得下「立即扫描 / 仅缓存 / 保存参数」。 */
@Composable
internal fun TailAction(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        color = StockColors.Accent,
        fontSize = FONT_BODY.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .padding(horizontal = 1.dp)
            .border(0.5.dp, StockColors.Accent, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

internal const val PAD_H = 10
internal const val FONT_TITLE = 13
internal const val FONT_BODY = 12
internal const val FONT_SMALL = 11
internal const val SPACER = 6
internal const val LABEL_W = 96
internal const val FIELD_H = 34
