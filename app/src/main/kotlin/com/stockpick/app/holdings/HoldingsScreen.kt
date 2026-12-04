package com.stockpick.app.holdings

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.manage.ConfirmDialog
import com.stockpick.app.ui.StockDetailData
import com.stockpick.app.ui.StockDetailDialog
import com.stockpick.app.detail.MarketDetailRepository
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.core.designsystem.priceColor
import com.stockpick.core.model.Quote
import com.stockpick.domain.manage.model.Holding
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.market.spi.UniverseScope
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.spi.KlineSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val REFRESH_MS = 15_000L
private const val DAY_MS = 86_400_000.0
private const val ROW_HEIGHT = 62
private const val HEADER_FONT = 11
private const val ROW_FONT = 13
private const val TITLE_FONT = 15
private const val PERCENT = 100.0
private const val THIN_DIVIDER = 0.5
private const val W_NAME = 1.6f
private const val W_CELL = 1f
private const val KLINE_LIMIT = 90

/** 持仓页依赖：配置仓、报价通道、名称库、日线（点开看 K 线）。 */
internal class HoldingDeps(
    val repository: ManageRepository,
    val router: SourceRouter,
    val universe: StockUniverse,
    val klines: KlineSource,
    val details: MarketDetailRepository,
)

private data class HoldingRow(
    val holding: Holding,
    val name: String,
    val quote: Quote?,
)

/**
 * 我的持仓：成本价是卖出规则的真实依据，因此这一页不是"记账"，而是策略输入。
 * 列表实时报价，显示成本、现价、浮动盈亏与持仓天数。
 */
@Suppress("LongMethod") // 一页清单：表头、汇总、列表、建仓/编辑/删除三个弹窗，同属一个作用域
@Composable
internal fun HoldingsScreen(deps: HoldingDeps, modifier: Modifier = Modifier) {
    val snapshot by deps.repository.state.collectAsState()
    val scope = rememberCoroutineScope()
    var quotes by remember { mutableStateOf<Map<String, Quote>>(emptyMap()) }
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Holding?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Holding?>(null) }
    var detail by remember { mutableStateOf<HoldingRow?>(null) }

    val symbols = snapshot.holdings.map { it.symbol }
    LaunchedEffect(deps.router, symbols) {
        while (true) {
            when (val outcome = deps.router.quotes(symbols)) {
                is Outcome.Success -> quotes = outcome.data.quotes.associateBy { it.code }
                is Outcome.Failure -> Unit
            }
            delay(REFRESH_MS)
        }
    }
    LaunchedEffect(deps.universe, symbols) {
        val outcome = runCatching { deps.universe.list(UniverseScope.ALL_A) }.getOrNull()
        val entries = (outcome as? Outcome.Success)?.data.orEmpty()
        names = entries.filter { it.symbol in symbols }.associate { it.symbol to it.name }
    }

    val rows = snapshot.holdings.map { HoldingRow(it, names[it.symbol] ?: it.symbol, quotes[it.symbol]) }
    Column(modifier = modifier.fillMaxWidth().background(StockColors.Background)) {
        Header(rows)
        HoldingHeaderRow()
        LazyColumn(modifier = Modifier.fillMaxWidth().background(StockColors.Card)) {
            items(rows, key = { it.holding.symbol }) { row ->
                HoldingRowView(
                    row = row,
                    actions = HoldingRowActions(
                        onClick = { detail = row },
                        onEdit = { editing = row.holding },
                        onDelete = { deleting = row.holding },
                    ),
                )
            }
            if (rows.isEmpty()) {
                item { EmptyHint { adding = true } }
            }
            item { AddRow { adding = true } }
        }
        error?.let {
            Text(it, color = StockColors.Accent, fontSize = HEADER_FONT.sp, modifier = Modifier.padding(12.dp))
        }
    }

    if (adding || editing != null) {
        HoldingDialog(
            draft = HoldingDraft(
                title = if (editing == null) "建仓" else "修改成本",
                symbol = editing?.symbol.orEmpty(),
                cost = editing?.costPrice?.let { String.format(Locale.CHINA, "%.2f", it) }.orEmpty(),
            ),
            onConfirm = { symbol, cost ->
                adding = false
                editing = null
                scope.launch {
                    val outcome = deps.repository.upsertHolding(symbol, cost, System.currentTimeMillis())
                    error = (outcome as? Outcome.Failure)?.let { "保存失败：${it.error}" }
                }
            },
            onDismiss = { adding = false; editing = null },
        )
    }
    deleting?.let { holding ->
        ConfirmDialog(
            title = "删除持仓",
            message = "将删除 ${holding.symbol} 的持仓记录，卖出规则会退回模拟成本。确定吗？",
            confirmLabel = "删除",
            onConfirm = {
                deleting = null
                scope.launch { deps.repository.removeHolding(holding.symbol) }
            },
            onDismiss = { deleting = null },
        )
    }
    detail?.let { row ->
        HoldingDetail(deps, row) { detail = null }
    }
}

/** 持仓详情：报价已有，再把日线补上，复用同一个个股面板。 */
@Composable
private fun HoldingDetail(deps: HoldingDeps, row: HoldingRow, onDismiss: () -> Unit) {
    var bars by remember(row.holding.symbol) { mutableStateOf<List<DailyBar>>(emptyList()) }
    LaunchedEffect(row.holding.symbol) {
        bars = runCatching { deps.klines.daily(row.holding.symbol, KLINE_LIMIT) }.getOrNull()
            ?.let { (it as? Outcome.Success)?.data?.bars }
            .orEmpty()
    }
    StockDetailDialog(
        data = StockDetailData(
            code = row.holding.symbol,
            name = row.name,
            price = row.quote?.last ?: row.holding.costPrice,
            changePct = row.quote?.let { changeOf(it) } ?: 0.0,
            bars = bars,
            costPrice = row.holding.costPrice,
            pnlPct = row.quote?.let { (it.last / row.holding.costPrice - 1.0) * PERCENT },
        ),
        onDismiss = onDismiss,
        extrasLoader = deps.details::load,
    )
}

@Composable
private fun Header(rows: List<HoldingRow>) {
    val avgChange = rows.mapNotNull { it.quote?.let(::changeOf) }.averageOrNull()
    val avgPnl = rows.mapNotNull { row ->
        row.quote?.let { (it.last / row.holding.costPrice - 1.0) * PERCENT }
    }.averageOrNull()
    Row(
        modifier = Modifier.fillMaxWidth().background(StockColors.Card).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("我的持仓", color = StockColors.Text, fontSize = TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
        Text("  ${rows.size} 只", color = StockColors.SubText, fontSize = HEADER_FONT.sp)
        Text(
            text = avgChange?.let { "  今日均 ${String.format(Locale.CHINA, "%+.2f%%", it)}" } ?: "",
            color = priceColor(avgChange ?: 0.0),
            fontSize = HEADER_FONT.sp,
        )
        Text(
            text = avgPnl?.let { "  浮动均 ${String.format(Locale.CHINA, "%+.1f%%", it)}" } ?: "",
            color = priceColor(avgPnl ?: 0.0),
            fontSize = HEADER_FONT.sp,
        )
    }
}

private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()

@Composable
private fun HoldingHeaderRow() {
    Row(
        modifier = Modifier.fillMaxWidth().background(StockColors.Card).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCell("名称/成本", W_NAME)
        HeaderCell("现价", W_CELL)
        HeaderCell("盈亏", W_CELL)
        HeaderCell("天数", W_CELL)
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, weight: Float) {
    Text(text, color = StockColors.SubText, fontSize = HEADER_FONT.sp, modifier = Modifier.weight(weight))
}

@Composable
private fun HoldingRowView(row: HoldingRow, actions: HoldingRowActions) {
    val pnl = row.quote?.let { (it.last / row.holding.costPrice - 1.0) * PERCENT }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT.dp)
            .clickable(onClick = actions.onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(W_NAME)) {
            Text(row.name, color = StockColors.Text, fontSize = ROW_FONT.sp, maxLines = 1)
            Text(
                text = "${row.holding.symbol}  @${String.format(Locale.CHINA, "%.2f", row.holding.costPrice)}",
                color = StockColors.SubText,
                fontSize = HEADER_FONT.sp,
            )
        }
        Cell(row.quote?.let { String.format(Locale.CHINA, "%.2f", it.last) } ?: "--", priceColor(pnl ?: 0.0))
        Cell(pnl?.let { String.format(Locale.CHINA, "%+.2f%%", it) } ?: "--", priceColor(pnl ?: 0.0))
        Cell(holdingDays(row.holding), StockColors.SubText)
    }
    RowActionsInline(actions.onEdit, actions.onDelete)
    HorizontalDivider(
        color = StockColors.Divider,
        thickness = THIN_DIVIDER.dp,
        modifier = Modifier.padding(start = 12.dp),
    )
}

/** 行内三个动作打包：跳转详情、改成本、删除。 */
private class HoldingRowActions(
    val onClick: () -> Unit,
    val onEdit: () -> Unit,
    val onDelete: () -> Unit,
)

@Composable
private fun RowScope.Cell(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        color = color,
        fontSize = ROW_FONT.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.weight(W_CELL),
    )
}

/** 行内编辑/删除做成小字按钮，比长按菜单更好发现。 */
@Composable
private fun RowActionsInline(onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 2.dp)) {
        Text(
            text = "改成本",
            color = StockColors.SubText,
            fontSize = HEADER_FONT.sp,
            modifier = Modifier.clickable(onClick = onEdit).padding(end = 12.dp),
        )
        Text(
            text = "删除",
            color = StockColors.SubText,
            fontSize = HEADER_FONT.sp,
            modifier = Modifier.clickable(onClick = onDelete),
        )
    }
}

private fun holdingDays(holding: Holding): String {
    val days = ((System.currentTimeMillis() - holding.openedAt) / TimeUnit.DAYS.toMillis(1)).coerceAtLeast(0)
    return "${days}天"
}

@Composable
private fun EmptyHint(onAdd: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text("还没有持仓。建仓后，卖出规则会用你的真实成本判断止损止盈。", color = StockColors.SubText, fontSize = ROW_FONT.sp)
        Button(onClick = onAdd, shape = RoundedCornerShape(4.dp), modifier = Modifier.padding(top = 8.dp)) {
            Text("建第一笔仓", fontSize = ROW_FONT.sp)
        }
    }
}

@Composable
private fun AddRow(onAdd: () -> Unit) {
    Text(
        text = "＋ 建仓 / 添加持仓",
        color = StockColors.Accent,
        fontSize = ROW_FONT.sp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onAdd).padding(16.dp),
    )
}

/** 建仓草稿：标题 + 代码 + 成本，弹窗只负责编辑这三项。 */
private data class HoldingDraft(val title: String, val symbol: String, val cost: String)

@Composable
private fun HoldingDialog(
    draft: HoldingDraft,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var symbol by remember { mutableStateOf(draft.symbol) }
    var cost by remember { mutableStateOf(draft.cost) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(draft.title) },
        text = {
            Column {
                OutlinedTextField(
                    value = symbol,
                    onValueChange = { symbol = it },
                    label = { Text("股票代码（600519 / sh600519）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cost,
                    onValueChange = { cost = it },
                    label = { Text("成本价") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(symbol, cost) },
                shape = RoundedCornerShape(4.dp),
                colors = ButtonDefaults.buttonColors(containerColor = StockColors.Accent),
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun changeOf(quote: Quote): Double =
    if (quote.prevClose <= 0.0) 0.0 else (quote.last / quote.prevClose - 1.0) * PERCENT
