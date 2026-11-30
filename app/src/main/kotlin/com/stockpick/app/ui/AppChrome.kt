package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.router.SourceRouter
import kotlinx.coroutines.delay
import java.util.Locale

/** 顶部指数条数据：上证 / 深成 / 创业板。 */
private val INDEX_CODES = listOf("000001.SH", "399001.SZ", "399006.SZ")
private val INDEX_NAMES = mapOf(
    "000001.SH" to "上证",
    "399001.SZ" to "深成",
    "399006.SZ" to "创业板",
)
private const val REFRESH_MS = 15_000L
private const val INDEX_FONT = 12
private const val PERCENT = 100.0

/**
 * 同花顺式顶部指数条：深色底、三列点位、红涨绿跌。
 * 取数仍走 SourceRouter，失败时静默保留上一次值，不打断页面。
 */
@Composable
fun IndexBar(router: SourceRouter, modifier: Modifier = Modifier) {
    var quotes by remember { mutableStateOf<Map<String, Quote>>(emptyMap()) }
    LaunchedEffect(router) {
        while (true) {
            when (val outcome = router.quotes(INDEX_CODES)) {
                is Outcome.Success -> quotes = outcome.data.quotes.associateBy { it.code }
                is Outcome.Failure -> Unit
            }
            delay(REFRESH_MS)
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(StockColors.IndexBg)
            .padding(vertical = 6.dp, horizontal = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        INDEX_CODES.forEach { code ->
            IndexCell(INDEX_NAMES.getValue(code), quotes[code])
        }
    }
}

@Composable
private fun IndexCell(name: String, quote: Quote?) {
    val change = if (quote == null || quote.prevClose <= 0.0) 0.0 else (quote.last / quote.prevClose - 1.0) * PERCENT
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = name,
            color = StockColors.IndexSubText,
            fontSize = INDEX_FONT.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = quote?.let { String.format(Locale.CHINA, "%.2f", it.last) } ?: "--",
                color = com.stockpick.core.designsystem.priceColor(change),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = if (quote == null) "" else String.format(Locale.CHINA, "  %+.2f%%", change),
                color = com.stockpick.core.designsystem.priceColor(change),
                fontSize = INDEX_FONT.sp,
            )
        }
    }
}

/** 整页覆盖的返回条：左边「‹ 返回」，中间标题，白底分隔线。 */
@Composable
fun BackBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹ 返回",
            color = StockColors.SubText,
            fontSize = 14.sp,
            modifier = Modifier.clickable(onClick = onBack).padding(end = 10.dp),
        )
        Text(title, color = StockColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 底部导航项：文字 + 选中态红条，模仿券商 App 的 tab 栏。 */
data class BottomTab(val label: String)

@Composable
fun BottomBar(tabs: List<BottomTab>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(top = 8.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tabs.forEachIndexed { index, tab ->
            val active = index == selected
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(index) }
                    .padding(vertical = 6.dp),
            ) {
                Text(
                    text = tab.label,
                    color = if (active) StockColors.Accent else StockColors.SubText,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = " ",
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(width = 18.dp, height = 3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (active) StockColors.Accent else Color.Transparent),
                    fontSize = 1.sp,
                )
            }
        }
    }
}
