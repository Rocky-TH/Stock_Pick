package com.stockpick.app.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stockpick.core.common.Outcome
import com.stockpick.core.designsystem.StockColors
import com.stockpick.domain.manage.model.PoolCandidate
import com.stockpick.domain.manage.model.PoolFilter
import com.stockpick.domain.manage.model.PoolFilterEngine
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val FIELD_FONT = 12
private const val ROW_FONT = 12
private const val NOTE_FONT = 11
private const val MIN_DIALOG_WIDTH = 0.96f
private const val CAP_WAN_YI = 10_000.0

/** 输入停顿这么久才联网检索：逐字敲不会每按一下就打一次接口。 */
private const val SEARCH_DEBOUNCE_MS = 450L

/** 市值展示：过万亿换成「万亿」，避免一长串「18514亿」把相邻价格挤在一起。 */
internal fun capText(yi: Double?): String = when {
    yi == null -> "—"
    yi >= CAP_WAN_YI -> String.format("%.2f万亿", yi / CAP_WAN_YI)
    else -> String.format("%.0f亿", yi)
}

/** 档案时间只到分钟：筛选时看到的是快照，想更新点「刷新档案」。 */
private fun stamp(at: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(at))

/** 股票池添加弹窗的可变状态：条件输入、候选全集、已选集合，以及在线检索兜底。 */
@Suppress("TooManyFunctions") // 条件、候选、勾选、在线兜底都挂在同一个弹窗状态上，拆开要传更多参数
private class PoolAddState(private val ctx: ManagerContext, private val pool: StockPool) {
    var keyword by mutableStateOf("")
    var minPrice by mutableStateOf("")
    var maxPrice by mutableStateOf("")
    var minCap by mutableStateOf("")
    var maxCap by mutableStateOf("")
    var industry by mutableStateOf("")

    var entries by mutableStateOf<List<PoolCandidate>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var done by mutableStateOf(0)
        private set
    var total by mutableStateOf(0)
        private set
    var note by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 本地清单没命中时的在线结果（东财 suggest），只用于本次勾选，不落库。 */
    var online by mutableStateOf<List<PoolCandidate>>(emptyList())
        private set
    var onlineBusy by mutableStateOf(false)
        private set
    var onlineNote by mutableStateOf<String?>(null)
        private set

    /** 已经为哪个关键词查过在线；同一个词不重复打接口。 */
    private var searchedKeyword by mutableStateOf("")

    /** 提交中：按钮变「加入中…」并禁用，避免连点产生多次合并。 */
    var submitting by mutableStateOf(false)
        private set

    /** 提交失败原因：留在弹窗里显示，不清空已选项，用户可以直接重试。 */
    var submitError by mutableStateOf<String?>(null)
        private set

    fun beginSubmit() {
        submitting = true
        submitError = null
    }

    fun endSubmit(error: String?) {
        submitting = false
        submitError = error
    }

    /** 改关键词就丢掉上一轮的在线结果，避免"搜 A 显示 B 的结果"。 */
    fun changeKeyword(value: String) {
        keyword = value
        online = emptyList()
        onlineNote = null
        searchedKeyword = ""
    }

    val filter: PoolFilter
        get() = PoolFilter(
            keyword = keyword,
            minPrice = minPrice.trim().toDoubleOrNull(),
            maxPrice = maxPrice.trim().toDoubleOrNull(),
            minCapYi = minCap.trim().toDoubleOrNull(),
            maxCapYi = maxCap.trim().toDoubleOrNull(),
            industry = industry.trim(),
        )

    /**
     * 列表 = 本地命中的候选 + 在线检索到的票。
     *
     * 在线结果已经由东财按关键词（含拼音首字母）匹配过，所以不再拿关键词和价格/市值条件过一遍——
     * 否则「gxkj」这种拼音输入会把刚查到的「光迅科技」又筛掉，界面表现成"在线查到 2 只但列表空白"。
     */
    val results: List<PoolCandidate>
        get() {
            val local = PoolFilterEngine.apply(entries, filter)
            if (online.isEmpty()) return local
            val seen = local.mapTo(HashSet()) { it.symbol }
            return local + online.filter { seen.add(it.symbol) }
        }

    /** 当前列表条数：状态行上的「命中 N 只」与「全选当前」都以此为准。 */
    val matchCount: Int get() = results.size

    /** 关键词在本地清单里有没有命中（不看价格/市值/行业）。 */
    val localKeywordHit: Int
        get() = if (keyword.isBlank()) 0 else entries.count { PoolFilterEngine.matchesKeyword(it, keyword) }

    /** 关键词本身都没命中 → 本地清单可能缺票，值得联网查一次。 */
    val shouldSearchOnline: Boolean
        get() = keyword.trim().length >= 2 && localKeywordHit == 0 && searchedKeyword != keyword.trim()

    /**
     * 本地清单没命中时联网查一次：命中就并进候选列表，搜不到就把原因写进提示。
     *
     * 只对同一个关键词查一次，输入过程中由界面做去抖，避免每敲一个字打一次接口。
     */
    suspend fun searchOnline() {
        if (onlineBusy) return
        val text = keyword.trim()
        if (text.length < 2) return
        onlineBusy = true
        searchedKeyword = text
        val found = runCatching { SymbolLookup(ctx.transport).search(text) }.getOrDefault(emptyList())
        online = found
        onlineNote = if (found.isEmpty()) {
            "本地清单与在线检索都没有「$text」：确认代码/简称，或点「刷新清单」重拉一份全市场清单"
        } else {
            "本地清单里没有，已联网找到 ${found.size} 只（可勾选加入）"
        }
        onlineBusy = false
    }

    /** 清掉价格/市值/行业条件，只按关键词找：用来排除"被条件筛掉了"这种假性搜不到。 */
    fun clearConditions() {
        minPrice = ""
        maxPrice = ""
        minCap = ""
        maxCap = ""
        industry = ""
    }

    fun toggle(symbol: String) {
        selected = if (symbol in selected) selected - symbol else selected + symbol
    }

    fun selectAllVisible() {
        selected = selected + results.map { it.symbol }
    }

    fun clearSelection() {
        selected = emptySet()
    }

    /** 打开即载入：先取全市场清单（12h 缓存），再取行情档案（30min 缓存）。 */
    suspend fun load(force: Boolean) {
        if (loading) return
        loading = true
        error = null
        note = null
        done = 0
        total = 0
        val listed = fetchUniverse(force)
        if (listed == null) {
            loading = false
            return
        }
        total = listed.size
        fillProfiles(listed, force)
        loading = false
    }

    private suspend fun fetchUniverse(force: Boolean): List<UniverseEntry>? =
        when (val result = ctx.universe.list(UniverseScope.ALL_A, force)) {
            is Outcome.Failure -> {
                error = "全市场清单不可用：${result.error}"
                null
            }
            is Outcome.Success -> result.data
        }

    private suspend fun fillProfiles(listed: List<UniverseEntry>, force: Boolean) {
        val result = ctx.profiles.snapshot(listed.map { it.symbol }, force) { d, t ->
            done = d
            total = t
        }
        when (result) {
            is Outcome.Failure -> {
                // 档案拿不到时仍允许按名称/代码添加，只是条件筛选不可用
                entries = listed.map { PoolCandidate(it.symbol, it.name) }
                error = "行情档案不可用（价格/市值/行业筛选暂不可用）：${result.error}"
            }
            is Outcome.Success -> {
                val byCode = result.data.profiles.associateBy { it.symbol }
                entries = listed.map { entry -> entry.toCandidate(byCode[entry.symbol]) }
                note = "本地库 ${result.data.fromCache} 只 · 补抓 ${result.data.fetched} 只" +
                    result.data.fetchedAt.takeIf { it > 0 }?.let { " · 档案时间 ${stamp(it)}" }.orEmpty()
            }
        }
    }
}

/** 清单条目 + 可选档案 → 候选行；名称优先用档案里的（更规范）。 */
private fun UniverseEntry.toCandidate(profile: StockProfile?): PoolCandidate =
    PoolCandidate(
        symbol = symbol,
        name = profile?.name?.takeIf { it.isNotBlank() } ?: name,
        price = profile?.price,
        marketCapYi = profile?.marketCapYi,
        industry = profile?.industry.orEmpty(),
    )

/**
 * 往股票池添加股票：名称/代码搜索 + 价格、总市值、行业条件过滤，勾选后批量加入。
 * 条件筛选与「条件筛选策略」是两码事——这里只决定加哪些票，不参与打分。
 *
 * 写操作交给调用方传进来的 [scope]（管理页的作用域，比弹窗活得久）：
 * 早前用弹窗自己的 rememberCoroutineScope，点「加入」后立刻 onDismiss，
 * 弹窗一销毁协程就被取消，一次勾多只时写盘还没落完就没了——界面不报错，池里也没进票。
 */
@Suppress("LongParameterList") // 弹窗输入就是这四样：上下文、目标池、外部作用域、关闭回调
@Composable
fun PoolAddDialog(ctx: ManagerContext, pool: StockPool, scope: CoroutineScope, onDismiss: () -> Unit) {
    val state = remember(pool.id) { PoolAddState(ctx, pool) }
    LaunchedEffect(pool.id) { state.load(false) }
    // 本地清单搜不到才去联网查，且同一个词只查一次：输入过程中 450ms 去抖
    LaunchedEffect(state.keyword) {
        delay(SEARCH_DEBOUNCE_MS)
        if (state.shouldSearchOnline) state.searchOnline()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(MIN_DIALOG_WIDTH),
            color = StockColors.Background,
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("向「${pool.name}」添加股票", fontSize = 15.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                DialogBody(
                    state = state,
                    onRefresh = { scope.launch { state.load(true) } },
                    onAdd = { submit(ctx, pool, scope, state, onDismiss) },
                )
            }
        }
    }
}

/** 提交已选：成功才关窗并提示新增数量，失败把原因留在弹窗里，勾选不丢。 */
@Suppress("LongParameterList") // 提交要拿到上下文、池、作用域、勾选状态与关闭回调
private fun submit(
    ctx: ManagerContext,
    pool: StockPool,
    scope: CoroutineScope,
    state: PoolAddState,
    onDismiss: () -> Unit,
) {
    val codes = state.selected.toList()
    if (codes.isEmpty() || state.submitting) return
    val before = pool.symbols.size
    state.beginSubmit()
    scope.launch {
        when (val result = ctx.repository.addPoolSymbols(pool.id, codes)) {
            is Outcome.Success -> {
                val total = result.data.pools.firstOrNull { it.id == pool.id }?.symbols?.size ?: before
                state.endSubmit(null)
                ctx.messenger.onNotice("已加入 ${codes.size} 只（新增 ${total - before} 只），池内共 $total 只")
                onDismiss()
            }
            is Outcome.Failure -> state.endSubmit("加入失败：${result.error}")
        }
    }
}

@Composable
private fun ColumnScope.DialogBody(state: PoolAddState, onRefresh: () -> Unit, onAdd: () -> Unit) {
    SearchField(state)
    FilterFields(state)
    StatusLine(state, onRefresh)
    if (state.loading) {
        LinearProgressIndicator(
            progress = { if (state.total > 0) state.done.toFloat() / state.total else 0f },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            color = StockColors.Accent,
        )
    }
    state.error?.let {
        Text(
            it,
            color = StockColors.Accent,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.padding(vertical = 2.dp),
        )
    }
    HorizontalDivider(color = StockColors.Divider)
    ResultList(state, modifier = Modifier.weight(1f))
    Footer(state, onAdd)
}

@Composable
private fun SearchField(state: PoolAddState) {
    OutlinedTextField(
        value = state.keyword,
        onValueChange = state::changeKeyword,
        label = { Text("搜索：股票名称 / 代码 / 拼音首字母", fontSize = FIELD_FONT.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = FIELD_FONT.sp),
    )
}

@Composable
private fun FilterFields(state: PoolAddState) {
    RangeRow(
        left = state.minPrice,
        right = state.maxPrice,
        onLeft = { state.minPrice = it },
        onRight = { state.maxPrice = it },
        leftLabel = "价格≥",
        rightLabel = "价格≤",
    )
    RangeRow(
        left = state.minCap,
        right = state.maxCap,
        onLeft = { state.minCap = it },
        onRight = { state.maxCap = it },
        leftLabel = "市值≥(亿)",
        rightLabel = "市值≤(亿)",
    )
    OutlinedTextField(
        value = state.industry,
        onValueChange = { state.industry = it },
        label = { Text("行业含（如 银行 / 电池 / 白酒）", fontSize = FIELD_FONT.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = FIELD_FONT.sp),
    )
}

@Suppress("LongParameterList") // 一行两个输入框 + 两个标签 + 两个回调，拆开反而更绕
@Composable
private fun RangeRow(
    left: String,
    right: String,
    onLeft: (String) -> Unit,
    onRight: (String) -> Unit,
    leftLabel: String,
    rightLabel: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = left,
            onValueChange = onLeft,
            label = { Text(leftLabel, fontSize = FIELD_FONT.sp) },
            singleLine = true,
            modifier = Modifier.weight(1f),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = FIELD_FONT.sp),
        )
        OutlinedTextField(
            value = right,
            onValueChange = onRight,
            label = { Text(rightLabel, fontSize = FIELD_FONT.sp) },
            singleLine = true,
            modifier = Modifier.weight(1f),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = FIELD_FONT.sp),
        )
    }
}

@Composable
private fun StatusLine(state: PoolAddState, onRefresh: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = statusText(state),
                fontSize = NOTE_FONT.sp,
                color = StockColors.SubText,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRefresh) { Text("刷新清单", fontSize = NOTE_FONT.sp) }
        }
        state.onlineNote?.let {
            Text(it, fontSize = NOTE_FONT.sp, color = StockColors.Accent)
        }
    }
}

private fun statusText(state: PoolAddState): String = when {
    state.loading && state.total > 0 -> "正在补抓库里缺失的档案 ${state.done}/${state.total}"
    state.loading -> "正在查本地数据库…（库为空才联网拉清单）"
    state.onlineBusy -> "本地清单没有命中，正在联网检索…"
    else -> "命中 ${state.matchCount} 只 · 已选 ${state.selected.size} 只" + (state.note?.let { " · $it" } ?: "")
}

@Composable
private fun ResultList(state: PoolAddState, modifier: Modifier) {
    val rows = state.results
    when {
        state.loading && rows.isEmpty() -> Text(
            "载入中…",
            fontSize = NOTE_FONT.sp,
            color = StockColors.SubText,
            modifier = Modifier.padding(8.dp),
        )
        rows.isEmpty() -> NoResultHint(state)
        else -> LazyColumn(modifier = modifier.fillMaxWidth()) {
            items(rows, key = { it.symbol }) { candidate ->
                CandidateRow(
                    candidate = candidate,
                    checked = candidate.symbol in state.selected,
                    onToggle = { state.toggle(candidate.symbol) },
                )
            }
        }
    }
}

/**
 * 搜不到时的解释与出口：是关键词没命中（联网也没查到）、还是被价格/市值/行业条件筛掉了。
 * 给出「只按名称找」与「刷新清单」两条出路，而不是一句"没有符合条件的股票"就结束。
 */
@Composable
private fun NoResultHint(state: PoolAddState) {
    Column(modifier = Modifier.padding(8.dp)) {
        Text(
            text = if (state.onlineBusy) {
                "本地清单没有，正在联网检索…"
            } else if (state.keyword.isNotBlank()) {
                "没找到「${state.keyword.trim()}」：可能是本地清单里缺这只票，或价格/市值/行业条件把它筛掉了。"
            } else {
                "当前条件下没有股票：试着放宽价格/市值区间，或换个行业关键词。"
            },
            fontSize = NOTE_FONT.sp,
            color = StockColors.SubText,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (state.keyword.isNotBlank() && state.filter.hasCondition) {
                TextButton(onClick = state::clearConditions) { Text("只按名称找", fontSize = NOTE_FONT.sp) }
            }
        }
    }
}

@Composable
private fun Footer(state: PoolAddState, onAdd: () -> Unit) {
    HorizontalDivider(color = StockColors.Divider)
    state.submitError?.let {
        Text(
            text = it,
            color = StockColors.Accent,
            fontSize = NOTE_FONT.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("已选 ${state.selected.size} 只", fontSize = ROW_FONT.sp)
        TextButton(onClick = state::selectAllVisible, enabled = state.results.isNotEmpty()) {
            Text("全选当前 ${state.results.size}", fontSize = NOTE_FONT.sp)
        }
        TextButton(onClick = state::clearSelection, enabled = state.selected.isNotEmpty()) {
            Text("清空", fontSize = NOTE_FONT.sp)
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = onAdd, enabled = state.selected.isNotEmpty() && !state.submitting) {
            Text(if (state.submitting) "加入中…" else "加入股票池")
        }
    }
}
