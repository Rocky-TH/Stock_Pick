// 颜色本身就是设计令牌，逐个提常量没有收益。
@file:Suppress("MagicNumber")

package com.stockpick.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 同花顺风格的配色：白底、A 股红涨绿跌、细分隔线。
 * 所有页面统一从这里取色，不在各页各写一套。
 */
object StockColors {
    val Up = Color(0xFFE0353A)
    val Down = Color(0xFF12A05C)
    val Text = Color(0xFF1A1A1A)
    val SubText = Color(0xFF8C8C8C)
    val Divider = Color(0xFFEDEDED)
    val Background = Color(0xFFF5F6F7)
    val Card = Color(0xFFFFFFFF)
    val Accent = Color(0xFFE0353A)
    val AccentSoft = Color(0xFFFDEDEE)
    val IndexBg = Color(0xFF2B2B2B)
    val IndexSubText = Color(0xFFB9B9B9)
    val White = Color(0xFFFFFFFF)
}

/** 涨红跌绿；平盘用次级文字色。 */
fun priceColor(change: Double): Color = when {
    change > 0.0 -> StockColors.Up
    change < 0.0 -> StockColors.Down
    else -> StockColors.SubText
}

private val LightColors = lightColorScheme(
    primary = StockColors.Accent,
    onPrimary = Color.White,
    secondary = StockColors.Up,
    background = StockColors.Background,
    onBackground = StockColors.Text,
    surface = StockColors.Card,
    onSurface = StockColors.Text,
    outline = StockColors.Divider,
)

@Composable
fun StockPickTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = LightColors, content = content)
}
