package com.stockpick.app.manage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.stockpick.app.backtest.PoolBacktestReport
import com.stockpick.app.ui.BackBar
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.core.model.Quote
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.manage.model.StrategyItem
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val REFRESH_MS = 15_000L
private const val QUOTE_LIMIT = 200
private const val ROW_FONT = 14
private const val NOTE_FONT = 11
private const val ROW_PADDING = 10
private const val ROW_VERTICAL_PADDING = 8
private const val PERCENT_BASE = 100.0
private const val THIN_DIVIDER = 0.5
private const val NAME_WEIGHT = 1.2f
private const val VALUE_WEIGHT = 0.7f

/**
 * 池内股票管理页：从池卡片点名称进来。
 *
 * 这里解决"这只池里到底有哪些票、要删谁"——列表给出代码、名称与当前价，
 * 每行右侧直接移除；增票仍走「搜索添加」的完整筛选弹窗。
 * 池可能很大（上限 12000 只），报价只取前 [QUOTE_LIMIT] 只，其余显示"—"并在页脚说明。
 */
@Suppress("LongMethod", "LongParameterList") // 页面骨架 + 五个输入（上下文、池、全量策略、作用域、返回）
@Composable
fun PoolDetailPage(
    ctx: ManagerContext,
    pool: StockPool,
    strategies: List<StrategyItem>,
    scope: CoroutineScope,
    onBack: () -> Unit,
) {
    var quotes by remember(pool.id) { mutableStateOf<Map<String, Quote>>(emptyMap()) }
    var names by remember(pool.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var adding by remember(pool.id) { mutableStateOf(false) }
    var clearing by remember(pool.id) { mutableStateOf(false) }
    var failed by remember(pool.id) { mutableStateOf(false) }
    var backtesting by remember(pool.id) { mutableStateOf(false) }
    var lastBacktest by remember(pool.id) { mutableStateOf<PoolBacktestReport?>(null) }

    LaunchedEffect(pool.id) { names = loadNames(ctx) }
    // 回测结论落盘后，下次进池直接回显；关弹窗时重读一次，刚跑完的那次立刻出现在工具条
    LaunchedEffect(pool.id, backtesting) {
        if (!backtesting) lastBacktest = runCatching { ctx.backtests?.load()?.get(pool.id) }.getOrNull()
    }
    val quoteCodes = remember(pool.symbols) { pool.symbols.take(QUOTE_LIMIT) }
    LaunchedEffect(pool.id, quoteCodes) {
        while (true) {
            when (val outcome = runCatching { ctx.router.quotes(quoteCodes) }.getOrNull()) {
                is Outcome.Success -> {
                    quotes = outcome.data.quotes.associateBy { it.code }
                    failed = false
                }
                else -> failed = quoteCodes.isNotEmpty()
            }
            delay(REFRESH_MS)
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(StockColors.Background)) {
        BackBar(title = "${pool.name} · ${pool.symbols.size} 只", onBack = onBack)
        DetailToolbar(
            pool = pool,
            failed = failed,
            backtestText = backtestSummary(lastBacktest),
            onBacktest = { backtesting = true },
            onAdd = { adding = true },
            onClear = { clearing = true },
        )
        HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
        if (pool.symbols.isEmpty()) {
            EmptyPoolHint()
        } else {
            SymbolList(
                pool = pool,
                quotes = quotes,
                names = names,
                onRemove = { symbol -> remove(ctx, scope, pool, symbol) },
            )
        }
    }

    if (adding) {
        PoolAddDialog(ctx = ctx, pool = pool, scope = scope, onDismiss = { adding = false })
    }
    if (backtesting) {
        PoolBacktestDialog(
            pool = pool,
            strategies = strategies,
            backtester = ctx.backtester,
            store = ctx.backtests,
            onDismiss = { backtesting = false },
        )
    }
    if (clearing) {
        ConfirmDialog(
            title = "清空股票池",
            message = "将把「${pool.name}」里的 ${pool.symbols.size} 只全部移除，池本身保留。确定吗？",
            confirmLabel = "清空",
            onConfirm = {
                clearing = false
                scope.launch {
                    when (val result = ctx.repository.setPoolSymbols(pool.id, "")) {
                        is Outcome.Success -> ctx.messenger.onNotice("已清空「${pool.name}」")
                        is Outcome.Failure -> ctx.messenger.onError("清空失败：${result.error}")
                    }
                }
            },
            onDismiss = { clearing = false },
        )
    }
}

/** 名称表：全市场清单在库里缓存 12 小时，切页面不会反复联网。 */
private suspend fun loadNames(ctx: ManagerContext): Map<String, String> {
    val listed = runCatching { ctx.universe.list(UniverseScope.ALL_A, false) }.getOrNull()
    return (listed as? Outcome.Success)?.data?.associate { it.symbol to it.name }.orEmpty()
}

@Suppress("LongParameterList") // 移除一只：上下文、作用域、池、代码，都是必需输入
private fun remove(ctx: ManagerContext, scope: CoroutineScope, pool: StockPool, symbol: String) {
    scope.launch {
        when (val result = ctx.repository.removePoolSymbol(pool.id, symbol)) {
            is Outcome.Success -> ctx.messenger.onNotice("已从「${pool.name}」移除 $symbol")
            is Outcome.Failure -> ctx.messenger.onError("移除失败：${result.error}")
        }
    }
}

@Suppress("LongParameterList") // 工具条：池、报价是否失败、回测摘要、四个动作
@Composable
private fun DetailToolbar(
    pool: StockPool,
    failed: Boolean,
    backtestText: String,
    onBacktest: () -> Unit,
    onAdd: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(StockColors.Card).padding(horizontal = ROW_PADDING.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (failed) "报价暂不可用" else "共 ${pool.symbols.size} 只",
                fontSize = NOTE_FONT.sp,
                color = StockColors.SubText,
                maxLines = 1,
            )
            Text(
                text = backtestText,
                fontSize = NOTE_FONT.sp,
                color = StockColors.SubText,
                maxLines = 1,
            )
        }
        TextButton(onClick = onBacktest, enabled = pool.symbols.isNotEmpty()) {
            Text("回测", fontSize = NOTE_FONT.sp)
        }
        TextButton(onClick = onAdd) { Text("搜索添加", fontSize = NOTE_FONT.sp) }
        TextButton(onClick = onClear, enabled = pool.symbols.isNotEmpty()) {
            Text("清空", fontSize = NOTE_FONT.sp)
        }
    }
}

@Composable
private fun EmptyPoolHint() {
    Text(
        text = "这个池还是空的。点「搜索添加」按名称/代码搜索，或用价格、市值、行业条件挑一批。",
        fontSize = NOTE_FONT.sp,
        color = StockColors.SubText,
        modifier = Modifier.padding(16.dp),
    )
}

@Suppress("LongParameterList") // 列表需要池、报价、名称表与移除回调四样
@Composable
private fun SymbolList(
    pool: StockPool,
    quotes: Map<String, Quote>,
    names: Map<String, String>,
    onRemove: (String) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize().background(StockColors.Card)) {
        items(pool.symbols, key = { it }) { symbol ->
            SymbolRow(
                symbol = symbol,
                name = names[symbol].orEmpty(),
                quote = quotes[symbol],
                onRemove = { onRemove(symbol) },
            )
            HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
        }
        item { QuoteFootNote(pool.symbols.size) }
    }
}

@Suppress("LongParameterList") // 一行：代码、名称、报价、移除
@Composable
private fun SymbolRow(symbol: String, name: String, quote: Quote?, onRemove: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ROW_PADDING.dp, vertical = ROW_VERTICAL_PADDING.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(NAME_WEIGHT)) {
            Text(name.ifBlank { symbol }, fontSize = ROW_FONT.sp, color = StockColors.Text, maxLines = 1)
            Text(symbol, fontSize = NOTE_FONT.sp, color = StockColors.SubText, fontFamily = FontFamily.Monospace)
        }
        Text(
            text = quote?.last?.let { String.format("%.2f", it) } ?: "—",
            fontSize = ROW_FONT.sp,
            fontWeight = FontWeight.Medium,
            color = priceColor(changeOf(quote)),
            modifier = Modifier.weight(VALUE_WEIGHT),
        )
        Text(
            text = changeOf(quote).takeIf { quote != null }?.let { String.format("%+.2f%%", it) } ?: "—",
            fontSize = ROW_FONT.sp,
            color = priceColor(changeOf(quote)),
            modifier = Modifier.weight(VALUE_WEIGHT),
        )
        TextButton(onClick = onRemove) { Text("移除", fontSize = NOTE_FONT.sp) }
    }
}

/** 涨跌幅（%）：以昨收为基准；缺昨收时按 0 处理，避免除零。 */
private fun changeOf(quote: Quote?): Double {
    val prev = quote?.prevClose ?: return 0.0
    if (prev <= 0.0) return 0.0
    return (quote.last - prev) / prev * PERCENT_BASE
}

@Composable
private fun QuoteFootNote(total: Int) {
    val text = if (total > QUOTE_LIMIT) {
        "共 $total 只，报价只取前 $QUOTE_LIMIT 只；其余按代码管理，移除不受影响。"
    } else {
        "报价每 15 秒刷新一次；名称取自本地全市场清单。"
    }
    Text(
        text = text,
        fontSize = NOTE_FONT.sp,
        color = StockColors.SubText,
        modifier = Modifier.fillMaxWidth().padding(horizontal = ROW_PADDING.dp, vertical = 12.dp),
    )
}
