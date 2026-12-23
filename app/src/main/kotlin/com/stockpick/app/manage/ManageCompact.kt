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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors

/**
 * 管理中心的小号排版件：折叠区块标题、折叠长说明、紧凑统计行、行内小按钮。
 *
 * 单独一个文件，是因为这几件东西在「数据源 / 股票池 / 策略 / 缓存」四个页签里都要用，
 * 而它们的存在目的只有一个：把默认不看的细节收起来，一屏多放一些能操作的东西。
 */

internal const val MGT_TITLE_FONT = 13
internal const val MGT_NOTE_FONT = 10
internal const val MGT_STAT_FONT = 13
internal const val MGT_NOTE_LINE = 15

/** 区块标题：左侧红竖条 + 标题 + 灰色说明（说明最多两行，不把首屏吃掉）。 */
@Composable
fun SectionHeader(title: String, subtitle: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 1.dp)) {
        Text(
            text = " ",
            modifier = Modifier
                .size(width = 2.dp, height = 12.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(StockColors.Accent),
            fontSize = 1.sp,
        )
        Column(modifier = Modifier.padding(start = 6.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = StockColors.Text, fontSize = MGT_TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
            subtitle?.let {
                Text(
                    text = it,
                    color = StockColors.SubText,
                    fontSize = MGT_NOTE_FONT.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 可折叠区块标题：整行可点，右侧 ▾/▴ 表明当前状态；副标题收起时也能读到。 */
@Suppress("LongParameterList") // 标题、副标题、展开态、点击，正好是这一行本身的四个属性
@Composable
fun SectionToggle(title: String, subtitle: String? = null, open: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = " ",
            modifier = Modifier
                .size(width = 2.dp, height = 12.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(StockColors.Accent),
            fontSize = 1.sp,
        )
        Column(
            modifier = Modifier.padding(start = 6.dp).weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(title, color = StockColors.Text, fontSize = MGT_TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
            subtitle?.let {
                Text(
                    text = it,
                    color = StockColors.SubText,
                    fontSize = MGT_NOTE_FONT.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(text = if (open) "▴" else "▾", color = StockColors.Accent, fontSize = MGT_NOTE_FONT.sp)
    }
}

/** 折叠说明：长口径默认收成一行「说明 ▾」，需要时再展开读全文。 */
@Composable
fun CollapsibleNote(text: String, label: String = "说明") {
    var open by remember(text) { mutableStateOf(false) }
    Text(
        text = if (open) "▴ 收起$label" else "▾ $label",
        color = StockColors.Accent,
        fontSize = MGT_NOTE_FONT.sp,
        modifier = Modifier.clickable { open = !open }.padding(vertical = 2.dp),
    )
    if (open) {
        Text(
            text = text,
            color = StockColors.SubText,
            fontSize = MGT_NOTE_FONT.sp,
            lineHeight = MGT_NOTE_LINE.sp,
        )
    }
}

/** 紧凑统计行：左标签右数值，十来项也能一屏看完。 */
@Composable
fun CompactStatRow(label: String, value: String, valueColor: Color = StockColors.Text) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = StockColors.SubText,
            fontSize = MGT_NOTE_FONT.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(value, color = valueColor, fontSize = MGT_STAT_FONT.sp, maxLines = 1)
    }
}

/** 卡片内的小动作按钮：默认 TextButton 的内边距太大，压到 6/0 才不会把行撑高。 */
@Composable
fun RowScope.SmallAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 24.dp),
    ) {
        Text(text, fontSize = MGT_NOTE_FONT.sp, maxLines = 1)
    }
}
