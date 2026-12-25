package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors

/**
 * 选择片的固定尺寸：比 Material FilterChip（32dp 高、带大内边距）矮，但比 M18 那版
 * 的 22dp 高一档——11sp、3dp 竖内边距在真机上反馈"字太小、点不住"，
 * 现在 13sp + 5dp 竖内边距约 28dp，仍是横滚一行的高度，点按面积明显变大。
 */
private val CHIP_RADIUS = 6.dp
private val CHIP_BORDER = 0.5.dp
private val CHIP_PADDING = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
private const val CHIP_FONT = 13

/**
 * 紧凑选择片：行情页的「所有股票池 / 各股票池」、选股页的池与数量档位都用它。
 *
 * 为什么不用 Material 的 FilterChip：默认最小高度 32dp + 8dp 内边距，
 * 两行标签就把顶部撑掉 90dp；这里按 13sp + 5dp 竖内边距压到约 28dp，
 * 既比 FilterChip 紧凑，又保证 "100"/"尾盘战法" 这类标签点得住。
 */
@Suppress("LongParameterList") // 文案 + 选中态 + 点击 + Modifier，Compose 组件的标准四件套，拆对象只会更难用
@Composable
internal fun CompactChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val border = if (selected) StockColors.Accent else StockColors.Divider
    Row(
        modifier = modifier
            .background(
                color = if (selected) StockColors.AccentSoft else Color.Transparent,
                shape = RoundedCornerShape(CHIP_RADIUS),
            )
            .border(width = CHIP_BORDER, color = border, shape = RoundedCornerShape(CHIP_RADIUS))
            .clickable(onClick = onClick)
            .padding(CHIP_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (selected) StockColors.Accent else StockColors.SubText,
            fontSize = CHIP_FONT.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** 折叠指示：收起时「▾ 详情」，展开时「▴ 收起」。 */
@Composable
internal fun ExpandHint(open: Boolean, label: String, onClick: () -> Unit) {
    Text(
        text = if (open) "▴ $label" else "▾ $label",
        color = StockColors.Accent,
        fontSize = CHIP_FONT.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 2.dp),
    )
}
