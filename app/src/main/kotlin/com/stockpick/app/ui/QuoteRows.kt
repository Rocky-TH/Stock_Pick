package com.stockpick.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.spi.KlineSource
import java.util.Locale

private const val ROW_HEIGHT = 48
private const val HEADER_FONT = 11
private const val ROW_FONT = 13
private const val PRICE_FONT = 14
private const val SUB_FONT = 10
private const val PERCENT = 100.0
private const val QUOTE_LIMIT = 90
private const val THIN_DIVIDER = 0.5
private const val W_NAME = 1.5f
private const val W_CELL = 1f

/** 行情页依赖，打包传入避免参数越堆越多。 */
internal class QuoteDeps(
    val router: SourceRouter,
    val universe: StockUniverse,
    val klines: KlineSource,
    val details: MarketDetailRepository,
)

/** 弹窗要展示的标的：代码、名称、当前报价（可能还没刷出来）。 */
internal data class QuoteTarget(val code: String, val name: String, val quote: Quote?, val cost: Double? = null)

/** 行数据：报价 + 名称 + 可选持仓成本。 */
internal data class QuoteRowData(val quote: Quote, val name: String, val cost: Double?)

@Composable
internal fun QuoteHeaderRow() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCell("名称/代码", W_NAME)
        HeaderCell("现价", W_CELL)
        HeaderCell("涨跌", W_CELL)
        HeaderCell("涨跌幅", W_CELL)
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, weight: Float) {
    Text(text = text, color = StockColors.SubText, fontSize = HEADER_FONT.sp, modifier = Modifier.weight(weight))
}

/** 一行行情：名称/代码 + 现价 + 涨跌额 + 涨跌幅，点开看日/周/月 K 线。 */
@Composable
internal fun QuoteRow(data: QuoteRowData, onClick: () -> Unit) {
    val quote = data.quote
    val change = changeOf(quote)
    val cost = data.cost
    val costChange = cost?.let { (quote.last / it - 1.0) * PERCENT }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(W_NAME)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(data.name, color = StockColors.Text, fontSize = ROW_FONT.sp, maxLines = 1)
                if (cost != null) HeldTag()
            }
            Text(
                text = costChange?.let {
                    String.format(Locale.CHINA, "持 @%.2f  %+.1f%%", cost, it)
                } ?: quote.code,
                color = costChange?.let(::priceColor) ?: StockColors.SubText,
                fontSize = SUB_FONT.sp,
                maxLines = 1,
            )
        }
        QuoteCell(money(quote.last), priceColor(change), PRICE_FONT)
        QuoteCell(String.format(Locale.CHINA, "%+.2f", quote.last - quote.prevClose), priceColor(change), ROW_FONT)
        QuoteCell(String.format(Locale.CHINA, "%+.2f%%", change), priceColor(change), ROW_FONT)
    }
    HorizontalDivider(
        color = StockColors.Divider,
        thickness = THIN_DIVIDER.dp,
        modifier = Modifier.padding(start = 10.dp),
    )
}

@Composable
private fun HeldTag() {
    Text(
        text = " 持",
        color = StockColors.Accent,
        fontSize = SUB_FONT.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun RowScope.QuoteCell(text: String, color: Color, fontSize: Int) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.weight(W_CELL),
    )
}

/** 详情弹窗：补一次日线再交给统一的 [StockDetailDialog]（含档案、分时、北向扩展）。 */
@Composable
internal fun QuoteDetail(deps: QuoteDeps, target: QuoteTarget, onDismiss: () -> Unit) {
    var bars by remember(target.code) { mutableStateOf<List<DailyBar>>(emptyList()) }
    LaunchedEffect(target.code) {
        bars = runCatching { deps.klines.daily(target.code, QUOTE_LIMIT) }.getOrNull()
            ?.let { (it as? Outcome.Success)?.data?.bars }
            .orEmpty()
    }
    val quote = target.quote
    val price = quote?.last ?: 0.0
    val cost = target.cost
    StockDetailDialog(
        data = StockDetailData(
            code = target.code,
            name = target.name,
            price = price,
            changePct = quote?.let { changeOf(it) } ?: 0.0,
            bars = bars,
            costPrice = cost,
            pnlPct = cost?.takeIf { it > 0.0 }?.let { (price / it - 1.0) * PERCENT },
        ),
        onDismiss = onDismiss,
        extrasLoader = deps.details::load,
    )
}

internal fun changeOf(quote: Quote): Double =
    if (quote.prevClose <= 0.0) 0.0 else (quote.last / quote.prevClose - 1.0) * PERCENT

internal fun money(value: Double): String = String.format(Locale.CHINA, "%.2f", value)
