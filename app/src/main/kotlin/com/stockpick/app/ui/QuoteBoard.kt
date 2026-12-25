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
import com.stockpick.app.strategy.SymbolSnapshot
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.market.paging.QuotePagingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val REFRESH_MS = 15_000L
private const val BIG_REFRESH_MS = 60_000L
private const val TITLE_FONT = 15
private const val HEADER_FONT = 12
private const val SUB_FONT = 11
private const val CHIP_GAP = 6
private const val BOTTOM_TRIGGER = 12
private const val FOOTER_PAD_H = 12
private const val FOOTER_PAD_V = 10
private const val PAD_H = 10

/** 范围 chip 条与卡片上边框之间的留白：贴边那条灰线压着 chip，看起来像被裁掉了一截。 */
private const val SCOPE_PAD_TOP = 8
private const val SCOPE_PAD_BOTTOM = 2

/** 范围选项：id 用 [SCOPE_POOLS] 或池 id。 */
internal class QuoteScopeOption(val id: String, val label: String)

/** 行情页的固定输入：取数依赖 + 可选股票池 + 逐票上次策略快照。 */
internal class QuoteBoardInput(
    val deps: QuoteDeps,
    val pools: List<StockPool>,
    val snaps: Map<String, SymbolSnapshot> = emptyMap(),
)

/** 当前选中的范围与切换回调。 */
internal class QuoteScopeState(val id: String, val onSelect: (String) -> Unit)

/** 范围条上的选项：「所有股票池」+ 每个股票池。 */
internal fun quoteScopeOptions(pools: List<StockPool>): List<QuoteScopeOption> = buildList {
    add(QuoteScopeOption(SCOPE_POOLS, "所有股票池"))
    pools.forEach { add(QuoteScopeOption(it.id, it.name)) }
}

/** 当前选中的范围：池被删掉后退回「所有股票池」，不至于停在空清单上。 */
internal fun effectiveScopeId(options: List<QuoteScopeOption>, scopeId: String): String =
    options.firstOrNull { it.id == scopeId }?.id ?: options.first().id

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
 * 同花顺式「自选行情」：顶部选范围（所有股票池 / 单个股票池），按涨跌幅排序展示报价。
 *
 * 股票池可能上千只而接口一次最多 50 个代码，因此按 [QuotePagingPolicy] 分批：
 * 首屏铺 4 批（200 只），滚动到底部附近再取下一批；刷新只覆盖已加载的前段，避免请求风暴。
 */
@Composable
internal fun QuoteBoard(input: QuoteBoardInput, scope: QuoteScopeState, holdings: Map<String, Double> = emptyMap()) {
    val options = quoteScopeOptions(input.pools)
    val activeId = effectiveScopeId(options, scope.id)
    val resolved = rememberScopeState(input, activeId)
    val feed = remember(resolved.codes) { QuoteFeed(input.deps.router, resolved.codes) }
    val listState = rememberLazyListState()
    val coroutine = rememberCoroutineScope()
    var target by remember { mutableStateOf<QuoteTarget?>(null) }
    FeedWiring(feed, listState, coroutine)

    val rows = remember(feed.quotes, resolved.names, holdings, input.snaps) {
        feed.quotes.values
            .map { quote ->
                QuoteRowData(
                    quote = quote,
                    name = resolved.names[quote.code] ?: quote.code,
                    cost = holdings[quote.code],
                    snap = input.snaps[quote.code],
                )
            }
            .sortedByDescending { changeOf(it.quote) }
    }
    val board = BoardState(feed, resolved.info).apply {
        label = options.firstOrNull { it.id == activeId }?.label ?: "所有股票池"
        heldCount = holdings.size
        onLoadMore = { coroutine.launch { feed.loadNext() } }
        onPick = { row -> target = QuoteTarget(row.quote.code, row.name, row.quote, row.cost, row.snap) }
    }

    Column(modifier = Modifier.fillMaxWidth().background(StockColors.Card)) {
        ScopeBar(options = options, scopeId = activeId, onSelect = scope.onSelect)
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
        mutableStateOf(ScopeState(emptyList(), emptyMap(), ScopeInfo.LOADING))
    }
    LaunchedEffect(scopeId, input.pools) {
        state = ScopeState(emptyList(), emptyMap(), ScopeInfo.LOADING)
        val resolved = resolveScope(input.deps.universe, scopeId, input.pools)
        state = ScopeState(resolved.codes, resolved.names, ScopeInfo(false, resolved.note))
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

/** 范围选择条：横向可滚，选中的选项红底红字；上下留白让 chip 与卡片边线分开。 */
@Composable
private fun ScopeBar(options: List<QuoteScopeOption>, scopeId: String, onSelect: (String) -> Unit) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PAD_H.dp, end = PAD_H.dp, top = SCOPE_PAD_TOP.dp, bottom = SCOPE_PAD_BOTTOM.dp),
        horizontalArrangement = Arrangement.spacedBy(CHIP_GAP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(options, key = { it.id }) { option ->
            CompactChip(text = option.label, selected = option.id == scopeId, onClick = { onSelect(option.id) })
        }
    }
}

/** 表头一行：范围名 + 只数/已出/持仓 + 刷新周期（失败时可点重试）。 */
@Composable
private fun BoardHeader(board: BoardState) {
    val feed = board.feed
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PAD_H.dp, vertical = 5.dp),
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
        feed.total == 0 -> "这里还没有股票：去「我的 → 股票池」新建并「搜索添加」几只，回来就能看行情"
        shown == 0 && feed.failed -> "报价取不到：点上方「重试」，或到「我的 → 数据源」换一个源"
        shown == 0 -> "正在拉取报价…"
        feed.loaded < feed.total -> "已显示 $shown / ${feed.total} 只，继续下滑自动加载"
        else -> "共 ${feed.total} 只，点任意一行看日/周/月 K 线"    }
}
