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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockpick.app.strategy.SymbolSnapshot
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.market.paging.QuotePagingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val REFRESH_MS = 15_000L
private const val BIG_REFRESH_MS = 60_000L

/**
 * 版式常量：整页与选股页共用一套尺子。
 *
 * M26 那版行情页是 chips 贴边（左右 10、上 8 下 2）、列表行左右 10 上下 4、表头 12sp，
 * 与选股页（列表 12/6、表头 11sp、池头 12/7）左右边缘和字号都对不上，两页切换时
 * 文字像左右跳动；表头字号还比选股页大一档。这里直接抄选股页的数：
 * 列表/表头/池头 12dp 水平内边距，垂直 6/6/7dp，表头 11sp，行高 52dp。
 */
private const val PAD_H = 12
private const val ROW_PAD_V = 6
private const val HEAD_PAD_V = 7
private const val TOOL_PAD_H = 10
private const val TOOL_PAD_TOP = 10
private const val TOOL_PAD_BOTTOM = 6
private const val FOOTER_PAD_V = 4
private const val CHIP_GAP = 8
private const val TITLE_FONT = 14
private const val HEADER_FONT = 11
private const val SUB_FONT = 11
private const val THIN_DIVIDER = 0.5
private const val BOTTOM_TRIGGER = 12

/** 范围选项：id 用 [SCOPE_POOLS] 或池 id；[name] 不带数量（池头标题用），[label] 带数量（chip 用）。 */
internal class QuoteScopeOption(val id: String, val name: String, val label: String)

/** 行情页的固定输入：取数依赖 + 可选股票池 + 逐票上次策略快照。 */
internal class QuoteBoardInput(
    val deps: QuoteDeps,
    val pools: List<StockPool>,
    val snaps: Map<String, SymbolSnapshot> = emptyMap(),
)

/** 当前选中的范围与切换回调。 */
internal class QuoteScopeState(val id: String, val onSelect: (String) -> Unit)

/**
 * 范围条上的选项：「所有股票池」+ 每个股票池。
 *
 * chip 带只数，与选股页的池 chips（「MyPool 10」）同一口径：选之前就知道这个范围有多大，
 * 不用点进去再数。内置范围池没有静态成分，只写名字。
 */
internal fun quoteScopeOptions(pools: List<StockPool>): List<QuoteScopeOption> = buildList {
    val custom = pools.count { it.kind == PoolKind.CUSTOM }
    val allName = "所有股票池"
    add(QuoteScopeOption(SCOPE_POOLS, allName, if (custom > 0) "$allName $custom" else allName))
    pools.forEach { pool ->
        val label = if (pool.symbols.isEmpty()) pool.name else "${pool.name} ${pool.symbols.size}"
        add(QuoteScopeOption(pool.id, pool.name, label))
    }
}

/** 当前选中的范围：池被删掉后退回「所有股票池」，不至于停在空清单上。 */
internal fun effectiveScopeId(options: List<QuoteScopeOption>, scopeId: String): String =
    options.firstOrNull { it.id == scopeId }?.id ?: options.first().id

/**
 * 池头第一行：范围名。
 *
 * 「所有股票池」补一句池数量，与选股页 `${scopeName}（${n} 个池）` 一致——
 * 用户在这里看到的是"2 个池合起来"，而不是一个说不清边界的"所有"。
 */
internal fun scopeTitle(options: List<QuoteScopeOption>, pools: List<StockPool>, scopeId: String): String {
    if (scopeId != SCOPE_POOLS) return options.firstOrNull { it.id == scopeId }?.name.orEmpty()
    val custom = pools.count { it.kind == PoolKind.CUSTOM }
    return if (custom > 0) "所有股票池（$custom 个池）" else "所有股票池"
}

/**
 * 池头第二行：只数与进度一句话。
 *
 * 旧版把「共 11 只 · 已出 6 · 持仓 3 · 15s 刷新」四段塞在一行，字号 12 又比选股页大一档，
 * 小屏上必然被挤成「15s 刷…」。现在只数留下，刷新周期挪到第一行右侧，「已显示 n/N」
 * 只在还没取全时出现——信息按"要不要现在看"排优先级。
 */
internal fun scopeSummary(total: Int, shown: Int, held: Int): String {
    if (total == 0) return "共 0 只"
    val shownPart = if (shown >= total) "已显示全部" else "已显示 $shown/$total"
    val heldPart = if (held > 0) " · 持仓 $held 只" else ""
    return "共 $total 只 · $shownPart$heldPart"
}

/** 清单解析的进行态与提示语。 */
private class ScopeInfo(val resolving: Boolean, val note: String?)

/** 解析结果：代码清单 + 名称表 + 状态。 */
private class ScopeState(val codes: List<String>, val names: Map<String, String>, val info: ScopeInfo)

/** 列表与表头共用的一份展示状态，避免每层都摊一堆参数。 */
private class BoardState(val feed: QuoteFeed, val scope: ScopeInfo) {
    var title = ""
    var heldCount = 0
    var onLoadMore: () -> Unit = {}
    var onPick: (QuoteRowData) -> Unit = {}
}

/**
 * 同花顺式「自选行情」：顶部选范围（所有股票池 / 单个股票池），按涨跌幅排序展示报价。
 *
 * 结构刻意与选股页对齐：工具条卡片（chips）→ 池头两行卡片 → 表格头 → 行 → 页脚，
 * 每段都以 0.5dp 分隔线收口。两页切换时左边缘、表头字号、行高都落在同一条线上。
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
        title = scopeTitle(options, input.pools, activeId)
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
        mutableStateOf(ScopeState(emptyList(), emptyMap(), ScopeInfo(true, null)))
    }
    LaunchedEffect(scopeId, input.pools) {
        state = ScopeState(emptyList(), emptyMap(), ScopeInfo(true, null))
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

/**
 * 工具条：只有范围 chips 一行，卡片底 + 分隔线收口，左右 10dp 与选股页工具条同边距。
 *
 * M26 那版把 chips 直接贴在页面最上沿（上 8 下 2、没有收口线），既没有"这是一个工具条"的容器感，
 * 又与下面表头的 12dp 边距错位——chip 左边缘比表格文字左边缘多出 2dp，看上去"歪了一点"。
 */
@Composable
private fun ScopeBar(options: List<QuoteScopeOption>, scopeId: String, onSelect: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(start = TOOL_PAD_H.dp, end = TOOL_PAD_H.dp, top = TOOL_PAD_TOP.dp, bottom = TOOL_PAD_BOTTOM.dp),
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(CHIP_GAP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(options, key = { it.id }) { option ->
                CompactChip(text = option.label, selected = option.id == scopeId, onClick = { onSelect(option.id) })
            }
        }
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

/**
 * 池头两行：第一行范围名 + 右侧刷新周期，第二行只数/已显示/持仓。
 *
 * 与选股页池头同一骨架（14sp 主行 + 11sp 副行 + 收起位），行情页右侧没有"收起"，
 * 换成刷新周期；失败时那一格变「刷新失败 重试」，重试入口就近，不用找。
 */
@Composable
private fun BoardHeader(board: BoardState) {
    val feed = board.feed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StockColors.Card)
            .padding(horizontal = PAD_H.dp, vertical = HEAD_PAD_V.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = board.title,
                color = StockColors.Text,
                fontSize = TITLE_FONT.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            RefreshStatus(feed)
        }
        Text(
            text = if (board.scope.resolving) {
                "正在读取股票清单…"
            } else {
                scopeSummary(feed.total, feed.quotes.size, board.heldCount)
            },
            color = StockColors.SubText,
            fontSize = SUB_FONT.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
    HorizontalDivider(color = StockColors.Divider, thickness = THIN_DIVIDER.dp)
}

/** 刷新周期：大范围 60s、小范围 15s，失败时不再报周期而是直接说失败，并把「重试」放在旁边。 */
@Composable
private fun RefreshStatus(feed: QuoteFeed) {
    Text(
        text = refreshLabel(feed),
        color = if (feed.failed) StockColors.Accent else StockColors.SubText,
        fontSize = SUB_FONT.sp,
        maxLines = 1,
        modifier = Modifier.padding(start = 6.dp),
    )
    if (feed.failed) {
        Text(
            text = "重试",
            color = StockColors.Accent,
            fontSize = SUB_FONT.sp,
            modifier = Modifier
                .clickable { feed.retry() }
                .padding(start = 6.dp, top = 2.dp, bottom = 2.dp),
        )
    }
}

/** 刷新周期文案。 */
private fun refreshLabel(feed: QuoteFeed): String = when {
    feed.failed -> "刷新失败"
    QuotePagingPolicy.isBig(feed.total) -> "60s 刷新"
    else -> "15s 刷新"
}

@Composable
private fun QuoteList(rows: List<QuoteRowData>, listState: LazyListState, board: BoardState) {
    LazyColumn(state = listState) {
        items(rows, key = { it.quote.code }) { row -> QuoteRow(row) { board.onPick(row) } }
        item { ListFooter(board, shown = rows.size) }
    }
}

/** 列表底部：加载进度、失败提示、加载更多按钮（边距与选股页页脚一致）。 */
@Composable
private fun ListFooter(board: BoardState, shown: Int) {
    val feed = board.feed
    val failed = board.scope.note != null || feed.failed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PAD_H.dp, vertical = FOOTER_PAD_V.dp),
    ) {
        Text(
            text = footerText(board, shown),
            color = if (failed) StockColors.Accent else StockColors.SubText,
            fontSize = SUB_FONT.sp,
            modifier = Modifier.padding(vertical = 1.dp),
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
        board.scope.note != null -> board.scope.note.orEmpty()
        feed.total == 0 -> "这里还没有股票：去「我的 → 股票池」新建并「搜索添加」几只，回来就能看行情"
        shown == 0 && feed.failed -> "报价取不到：点上方「重试」，或到「我的 → 数据源」换一个源"
        shown == 0 -> "正在拉取报价…"
        feed.loaded < feed.total -> "已显示 $shown / ${feed.total} 只，继续下滑自动加载"
        else -> "共 ${feed.total} 只，点任意一行看日/周/月 K 线"
    }
}
