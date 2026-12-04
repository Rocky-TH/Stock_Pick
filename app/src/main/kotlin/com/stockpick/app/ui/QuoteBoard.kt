package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.strategy.KlineChart
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.core.model.Quote
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.market.spi.UniverseScope
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.spi.KlineSource
import kotlinx.coroutines.delay
import java.util.Locale

private const val REFRESH_MS = 15_000L
private const val ROW_HEIGHT = 56
private const val HEADER_FONT = 11
private const val ROW_FONT = 13
private const val PRICE_FONT = 14
private const val TITLE_FONT = 15
private const val PERCENT = 100.0
private const val QUOTE_LIMIT = 90
private const val THIN_DIVIDER = 0.5
private const val W_NAME = 1.5f
private const val W_CELL = 1f

/** 自选股默认清单（MyPool 为空时使用）。 */
internal val DEFAULT_WATCHLIST = listOf(
    "600519.SH", "000001.SZ", "300750.SZ", "601318.SH", "000858.SZ",
    "002594.SZ", "600036.SH", "601899.SH", "000725.SZ", "300059.SZ",
)
private val DEFAULT_NAMES = mapOf(
    "600519.SH" to "贵州茅台",
    "000001.SZ" to "平安银行",
    "300750.SZ" to "宁德时代",
    "601318.SH" to "中国平安",
    "000858.SZ" to "五粮液",
    "002594.SZ" to "比亚迪",
    "600036.SH" to "招商银行",
    "601899.SH" to "紫金矿业",
    "000725.SZ" to "京东方A",
    "300059.SZ" to "东方财富",
)

/** 行情页依赖，打包传入避免参数越堆越多。 */
internal class QuoteDeps(
    val router: SourceRouter,
    val universe: StockUniverse,
    val klines: KlineSource,
    val details: MarketDetailRepository,
)

/** 弹窗要展示的标的：代码、名称、当前报价（可能还没刷出来）。 */
private data class QuoteTarget(val code: String, val name: String, val quote: Quote?, val cost: Double? = null)

/**
 * 同花顺式「自选行情」：15 秒刷新一批报价，按涨跌幅排序，点开看日/周/月 K 线。
 * 与选股页共用同一套取数通道，不另开网络栈。
 */
@Composable
internal fun QuoteBoard(deps: QuoteDeps, symbols: List<String>, holdings: Map<String, Double> = emptyMap()) {
    var quotes by remember { mutableStateOf<List<Quote>>(emptyList()) }
    var names by remember { mutableStateOf(DEFAULT_NAMES) }
    var failed by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<QuoteTarget?>(null) }

    LaunchedEffect(deps.universe, symbols) {
        val outcome = runCatching { deps.universe.list(UniverseScope.ALL_A) }.getOrNull()
        val entries = (outcome as? Outcome.Success)?.data.orEmpty().filter { it.symbol in symbols }
        if (entries.isNotEmpty()) names = names + entries.associate { it.symbol to it.name }
    }
    LaunchedEffect(deps.router, symbols) {
        while (true) {
            when (val outcome = deps.router.quotes(symbols)) {
                is Outcome.Success -> {
                    quotes = outcome.data.quotes
                    failed = false
                }
                is Outcome.Failure -> failed = true
            }
            delay(REFRESH_MS)
        }
    }

    Column(modifier = Modifier.fillMaxWidth().background(StockColors.Card)) {
        BoardHeader(count = symbols.size, failed = failed, heldCount = holdings.size)
        QuoteHeaderRow()
        QuoteList(quotes, QuoteMeta(names, holdings)) { quote, name ->
            target = QuoteTarget(quote.code, name, quote, holdings[quote.code])
        }
    }

    target?.let { pick ->
        val latest = quotes.firstOrNull { it.code == pick.code }
        QuoteDetail(deps, pick.copy(quote = latest), onDismiss = { target = null })
    }
}

/** 名称与持仓成本随列表一起传，避免行签名堆到四个参数。 */
private class QuoteMeta(val names: Map<String, String>, val holdings: Map<String, Double>)

/** 行数据：报价 + 名称 + 可选持仓成本。 */
private data class QuoteRowData(val quote: Quote, val name: String, val cost: Double?)

@Composable
private fun QuoteList(
    quotes: List<Quote>,
    meta: QuoteMeta,
    onPick: (Quote, String) -> Unit,
) {
    LazyColumn {
        items(quotes.sortedByDescending { changeOf(it) }, key = { it.code }) { quote ->
            val name = meta.names[quote.code] ?: quote.code
            QuoteRow(QuoteRowData(quote, name, meta.holdings[quote.code])) { onPick(quote, name) }
        }
        if (quotes.isEmpty()) {
            item { EmptyHint() }
        }
    }
}

@Composable
private fun BoardHeader(count: Int, failed: Boolean, heldCount: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("自选行情", color = StockColors.Text, fontSize = TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
        Text("  $count 只", color = StockColors.SubText, fontSize = HEADER_FONT.sp)
        if (heldCount > 0) Text("  · 持仓 $heldCount", color = StockColors.Accent, fontSize = HEADER_FONT.sp)
        Text(
            text = if (failed) "  刷新失败，稍后重试" else "  15s 刷新",
            color = StockColors.SubText,
            fontSize = HEADER_FONT.sp,
        )
    }
}

@Composable
private fun EmptyHint() {
    Text(
        text = "正在拉取报价…",
        color = StockColors.SubText,
        fontSize = ROW_FONT.sp,
        modifier = Modifier.padding(16.dp),
    )
}

@Composable
private fun QuoteHeaderRow() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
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

@Composable
private fun QuoteRow(data: QuoteRowData, onClick: () -> Unit) {
    val quote = data.quote
    val change = changeOf(quote)
    val cost = data.cost
    val costChange = cost?.let { (quote.last / it - 1.0) * PERCENT }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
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
                fontSize = HEADER_FONT.sp,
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
        modifier = Modifier.padding(start = 12.dp),
    )
}

@Composable
private fun HeldTag() {
    Text(
        text = " 持",
        color = StockColors.Accent,
        fontSize = HEADER_FONT.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun RowScope.QuoteCell(text: String, color: androidx.compose.ui.graphics.Color, fontSize: Int) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.weight(W_CELL),
    )
}

@Composable
private fun QuoteDetail(deps: QuoteDeps, target: QuoteTarget, onDismiss: () -> Unit) {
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

private fun changeOf(quote: Quote): Double =
    if (quote.prevClose <= 0.0) 0.0 else (quote.last / quote.prevClose - 1.0) * PERCENT

private fun money(value: Double): String = String.format(Locale.CHINA, "%.2f", value)
