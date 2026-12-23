package com.stockpick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.market.paging.QuotePagingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val REFRESH_MS = 15_000L
private const val BIG_REFRESH_MS = 60_000L
private const val TITLE_FONT = 14
private const val HEADER_FONT = 11
private const val SUB_FONT = 10
private const val CHIP_GAP = 6
private const val BOTTOM_TRIGGER = 12
private const val FOOTER_PAD_H = 12
private const val FOOTER_PAD_V = 10
private const val PAD_H = 10

/** 自选股默认清单（没有自建池或池为空时使用）。 */
internal val DEFAULT_WATCHLIST = listOf(
    "600519.SH", "000001.SZ", "300750.SZ", "601318.SH", "000858.SZ",
    "002594.SZ", "600036.SH", "601899.SH", "000725.SZ", "300059.SZ",
)

internal val DEFAULT_NAMES = mapOf(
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

/** 范围选项：id 用池 id，或用 [SCOPE_ALL] / [SCOPE_WATCH]。 */
internal class QuoteScopeOption(val id: String, val label: String)

/** 行情页的固定输入：取数依赖 + 可选股票池。 */
internal class QuoteBoardInput(val deps: QuoteDeps, val pools: List<StockPool>)

/** 当前选中的范围与切换回调。 */
internal class QuoteScopeState(val id: String, val onSelect: (String) -> Unit)

/** 范围条上的选项：全部 A 股、默认自选、每个股票池。 */
internal fun quoteScopeOptions(pools: List<StockPool>): List<QuoteScopeOption> = buildList {
    add(QuoteScopeOption(SCOPE_ALL, "全部A股"))
    add(QuoteScopeOption(SCOPE_WATCH, "默认自选"))
    pools.forEach { add(QuoteScopeOption(it.id, it.name)) }
}

/** 清单解析的进行态与提示语。 */
private class ScopeInfo(val resolving: Boolean, val note: String?) {
    companion object {
        val LOADING = ScopeInfo(true, null)
        val DONE = ScopeInfo(false, null)
    }
}

/** 解析结果：代码清单 + 名称表 + 状态。 */
private class ScopeState(val codes: List<String>, val names: Map<String, String>, val info: ScopeInfo)

/** 列表与表头共用的一份展示状态（含两个回调），避免每层都摊一堆参数。 */
private class BoardState(val feed: QuoteFeed, val scope: ScopeInfo) {
    var label = ""
    var heldCount = 0
    var onLoadMore: () -> Unit = {}
    var onPick: (QuoteRowData) -> Unit = {}
}

/**
 * 同花顺式「自选行情」：顶部选范围（全部A股 / 默认自选 / 各股票池），按涨跌幅排序展示报价。
 *
 * 全部 A 股有五千多只而接口一次最多 50 个代码，因此按 [QuotePagingPolicy] 分批：
 * 首屏铺 4 批（200 只），滚动到底部附近再取下一批；刷新只覆盖已加载的前段，避免请求风暴。
 */
@Composable
internal fun QuoteBoard(input: QuoteBoardInput, scope: QuoteScopeState, holdings: Map<String, Double> = emptyMap()) {
    val resolved = rememberScopeState(input, scope.id)
    val feed = remember(resolved.codes) { QuoteFeed(input.deps.router, resolved.codes) }
    val listState = rememberLazyListState()
    val coroutine = rememberCoroutineScope()
    var target by remember { mutableStateOf<QuoteTarget?>(null) }
    FeedWiring(feed, listState, coroutine)

    val rows = remember(feed.quotes, resolved.names, holdings) {
        feed.quotes.values
            .map { quote -> QuoteRowData(quote, resolved.names[quote.code] ?: quote.code, holdings[quote.code]) }
            .sortedByDescending { changeOf(it.quote) }
    }
    val board = BoardState(feed, resolved.info).apply {
        label = quoteScopeOptions(input.pools).firstOrNull { it.id == scope.id }?.label ?: "全部A股"
        heldCount = holdings.size
        onLoadMore = { coroutine.launch { feed.loadNext() } }
        onPick = { row -> target = QuoteTarget(row.quote.code, row.name, row.quote, row.cost) }
    }

    Column(modifier = Modifier.fillMaxWidth().background(StockColors.Card)) {
        ScopeBar(pools = input.pools, scopeId = scope.id, onSelect = scope.onSelect)
        BoardHeader(board)
        QuoteHeaderRow()
        QuoteList(rows, listState, board)
    }

    target?.let { pick -> QuoteDetail(input.deps, pick.copy(quote = feed.quotes[pick.code]), { target = null }) }
}

/** 范围清单解析：换范围/换池就重算一次，取不到清单时把提示留在 [ScopeInfo] 里。 */
@Composable
private fun rememberScopeState(input: QuoteBoardInput, scopeId: String): ScopeState {
    var state by remember(scopeId, input.pools) {
        mutableStateOf(ScopeState(emptyList(), DEFAULT_NAMES, ScopeInfo.LOADING))
    }
    LaunchedEffect(scopeId, input.pools) {
        state = ScopeState(emptyList(), DEFAULT_NAMES, ScopeInfo.LOADING)
        val resolved = resolveScope(input.deps.universe, scopeId, input.pools)
        state = ScopeState(resolved.codes, DEFAULT_NAMES + resolved.names, ScopeInfo(false, resolved.note))
    }
    return state
}

/** 取数与定时刷新：首屏铺一批、按大/小范围选刷新周期、滚到底部补下一批。 */
@Composable
private fun FeedWiring(feed: QuoteFeed, listState: LazyListState, scope: CoroutineScope) {
    LaunchedEffect(feed) {
        if (feed.total == 0) return@LaunchedEffect
        feed.loadUntil(QuotePagingPolicy.initialCount(feed.total))
        val interval = if (QuotePagingPolicy.isBig(feed.total)) BIG_REFRESH_MS else REFRESH_MS
        while (true) {
            delay(interval)
            feed.refreshLoaded()
        }
    }
    LaunchedEffect(listState, feed) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (last >= feed.quotes.size - BOTTOM_TRIGGER && feed.loaded < feed.total && !feed.busy) {
                    scope.launch { feed.loadNext() }
                }
            }
    }
}

/** 范围选择条：横向可滚，选中的选项红底红字。 */
@Composable
private fun ScopeBar(pools: List<StockPool>, scopeId: String, onSelect: (String) -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PAD_H.dp),
        horizontalArrangement = Arrangement.spacedBy(CHIP_GAP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(quoteScopeOptions(pools), key = { it.id }) { option ->
            CompactChip(text = option.label, selected = option.id == scopeId, onClick = { onSelect(option.id) })
        }
    }
}

/** 表头一行：范围名 + 只数/已出/持仓 + 刷新周期（失败时可点重试）。 */
@Composable
private fun BoardHeader(board: BoardState) {
    val feed = board.feed
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PAD_H.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(board.label, color = StockColors.Text, fontSize = TITLE_FONT.sp, fontWeight = FontWeight.SemiBold)
        Text("  ${countLabel(board)}", color = StockColors.SubText, fontSize = HEADER_FONT.sp)
        if (feed.loaded in 1 until feed.total) {
            Text("· 已出 ${feed.quotes.size}", color = StockColors.SubText, fontSize = HEADER_FONT.sp)
        }
        if (board.heldCount > 0) {
            Text("· 持仓 ${board.heldCount}", color = StockColors.Accent, fontSize = HEADER_FONT.sp)
        }
        Text(
            text = refreshLabel(feed),
            color = if (feed.failed) StockColors.Accent else StockColors.SubText,
            fontSize = HEADER_FONT.sp,
            modifier = Modifier.weight(1f),
        )
        if (feed.failed) {
            Text(
                text = "重试",
                color = StockColors.Accent,
                fontSize = HEADER_FONT.sp,
                modifier = Modifier
                    .clickable { feed.retry() }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

private fun countLabel(board: BoardState): String =
    if (board.scope.resolving) "读取中" else "共 ${board.feed.total} 只"

private fun refreshLabel(feed: QuoteFeed): String = when {
    feed.failed -> "· 刷新失败"
    QuotePagingPolicy.isBig(feed.total) -> "· 60s 刷新"
    else -> "· 15s 刷新"
}

@Composable
private fun QuoteList(rows: List<QuoteRowData>, listState: LazyListState, board: BoardState) {
    LazyColumn(state = listState) {
        items(rows, key = { it.quote.code }) { row -> QuoteRow(row) { board.onPick(row) } }
        item { ListFooter(board, shown = rows.size) }
    }
}

/** 列表底部：加载进度、失败提示、加载更多按钮。 */
@Composable
private fun ListFooter(board: BoardState, shown: Int) {
    val feed = board.feed
    val failed = board.scope.note != null || feed.failed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = FOOTER_PAD_H.dp, vertical = FOOTER_PAD_V.dp),
    ) {
        Text(
            text = footerText(board, shown),
            color = if (failed) StockColors.Accent else StockColors.SubText,
            fontSize = HEADER_FONT.sp,
        )
        if (shown > 0 && feed.loaded < feed.total) {
            TextButton(onClick = board.onLoadMore, enabled = !feed.busy) {
                Text(if (feed.busy) "加载中…" else "加载更多", fontSize = SUB_FONT.sp)
            }
        }
    }
}

private fun footerText(board: BoardState, shown: Int): String {
    val feed = board.feed
    return when {
        board.scope.resolving -> "正在读取股票清单…"
        board.scope.note != null -> board.scope.note
        feed.total == 0 -> "这个范围里还没有股票：去「我的 → 股票池」添加后再回来"
        shown == 0 && feed.failed -> "报价取不到：点上方「重试」，或到「我的 → 数据源」换一个源"
        shown == 0 -> "正在拉取报价…"
        feed.loaded < feed.total -> "已显示 $shown / ${feed.total} 只，继续下滑自动加载"
        else -> "共 ${feed.total} 只，点任意一行看日/周/月 K 线"
    }
}
