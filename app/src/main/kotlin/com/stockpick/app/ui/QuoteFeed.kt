package com.stockpick.app.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.Quote
import com.stockpick.domain.manage.model.PoolKind
import com.stockpick.domain.manage.model.StockPool
import com.stockpick.domain.market.paging.QuotePagingPolicy
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.spi.UniverseScope

/** 行情范围：所有自选池合并去重后的清单。 */
internal const val SCOPE_POOLS = "pools"

/**
 * 报价流：持有已取到的报价与游标，按 [QuotePagingPolicy] 一批一批往后取。
 *
 * 用普通类 + mutableState 而不是 ViewModel：离开页面就该丢，回来重新拉一次更省心。
 */
@Stable
internal class QuoteFeed(private val router: SourceRouter, val codes: List<String>) {
    var quotes by mutableStateOf<Map<String, Quote>>(emptyMap())
        private set
    var loaded by mutableStateOf(0)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    val total: Int get() = codes.size

    /** 连续取到 [target] 只为止；中途整批失败就停下，等用户点「重试」或下一轮刷新。 */
    suspend fun loadUntil(target: Int) {
        while (loaded < target && loaded < total) {
            if (!loadNext()) return
        }
    }

    /** 取下一批；返回是否成功。无论成败游标都前移，避免卡在同一批上反复打接口。 */
    suspend fun loadNext(): Boolean {
        if (busy) return false
        val window = QuotePagingPolicy.nextWindow(loaded, total) ?: return false
        busy = true
        val part = codes.subList(window.first, window.last + 1)
        val ok = merge(part)
        loaded = window.last + 1
        busy = false
        return ok
    }

    /** 只刷新已加载的前段（大范围有上限），不把已经滚过去的部分重新拉一遍。 */
    suspend fun refreshLoaded() {
        if (busy || loaded == 0) return
        busy = true
        val cap = QuotePagingPolicy.refreshWindow(loaded, total)
        QuotePagingPolicy.chunks(codes.take(cap)).forEach { part -> merge(part) }
        busy = false
    }

    /** 失败后手动重试：把游标退回到「还没取到报价」的位置，再从那里继续。 */
    fun retry() {
        if (busy) return
        loaded = quotes.size.coerceAtMost(total)
        failed = false
    }

    private suspend fun merge(part: List<String>): Boolean {
        val outcome = runCatching { router.quotes(part) }.getOrNull()
        return when (outcome) {
            is Outcome.Success -> {
                quotes = quotes + outcome.data.quotes.associateBy { it.code }
                failed = false
                true
            }
            else -> {
                failed = true
                false
            }
        }
    }
}

/** 范围解析结果：代码清单、名称表、以及取不到清单时的提示。 */
internal class ResolvedScope(val codes: List<String>, val names: Map<String, String>, val note: String?)

/**
 * 把范围 id 解析成代码清单。
 *
 * 只有两类范围：「所有股票池」（[SCOPE_POOLS]，合并所有自选池去重）与单个股票池。
 * 单个池若是内置范围池（全 A / 深市），仍走交易所清单；自选池直接用池内代码，
 * 名称从全市场清单补齐，取不到就退回显示代码。
 *
 * 合并口径只取自选池：内置池本身就是"全 A / 全深市"，把它并进来会让
 * 「所有股票池」变成全市场，反而又回到"显示不全"的老问题。
 */
internal suspend fun resolveScope(
    universe: com.stockpick.domain.market.spi.StockUniverse,
    scopeId: String,
    pools: List<StockPool>,
): ResolvedScope {
    val names = mutableMapOf<String, String>()
    val codes = when (scopeId) {
        SCOPE_POOLS -> mergedPools(pools, universe, names)
        else -> singlePool(scopeId, pools, universe, names)
    }
    val note = when {
        codes != null -> null
        pools.isEmpty() -> "还没有股票池：去「我的 → 股票池」新建一个，再「搜索添加」挑股"
        else -> "这个股票池还没有股票：进池用「搜索添加」挑几只再回来"
    }
    return ResolvedScope(codes.orEmpty(), names, note)
}

/** 所有股票池合并：自选池取代码，内置池（若被选中过）按交易所清单展开。 */
private suspend fun mergedPools(
    pools: List<StockPool>,
    universe: com.stockpick.domain.market.spi.StockUniverse,
    names: MutableMap<String, String>,
): List<String>? {
    val merged = LinkedHashSet<String>()
    pools.forEach { pool ->
        if (pool.kind == PoolKind.CUSTOM) merged += pool.symbols else merged += universeCodes(pool, universe, names)
    }
    if (merged.isEmpty()) return null
    fillNames(merged, universe, names)
    return merged.toList()
}

/** 单个池：自选池用池内代码；内置范围池按交易所清单。 */
@Suppress("LongParameterList") // 范围 ID + 池清单 + 清单源 + 名称表，都是取数必需，打包只会多一层
private suspend fun singlePool(
    scopeId: String,
    pools: List<StockPool>,
    universe: com.stockpick.domain.market.spi.StockUniverse,
    names: MutableMap<String, String>,
): List<String>? {
    val pool = pools.firstOrNull { it.id == scopeId } ?: return null
    if (pool.kind == PoolKind.CUSTOM) {
        if (pool.symbols.isEmpty()) return null
        fillNames(pool.symbols, universe, names)
        return pool.symbols
    }
    val codes = universeCodes(pool, universe, names)
    return codes.ifEmpty { null }
}

/** 内置范围池 → 交易所清单（全 A 或仅深市）。 */
private suspend fun universeCodes(
    pool: StockPool,
    universe: com.stockpick.domain.market.spi.StockUniverse,
    names: MutableMap<String, String>,
): List<String> {
    val scope = if (pool.kind == PoolKind.SZ_ONLY) UniverseScope.SZSE else UniverseScope.ALL_A
    val entries = runCatching { universe.list(scope) }.getOrNull()
        ?.let { (it as? Outcome.Success)?.data }
        .orEmpty()
    entries.forEach { names.putIfAbsent(it.symbol, it.name) }
    return entries.map { it.symbol }
}

/** 名称补齐：只查一次全市场清单，只留需要的代码，查不到就空着显示代码。 */
private suspend fun fillNames(
    codes: Collection<String>,
    universe: com.stockpick.domain.market.spi.StockUniverse,
    names: MutableMap<String, String>,
) {
    if (codes.all { it in names }) return
    val entries = runCatching { universe.list(UniverseScope.ALL_A) }.getOrNull()
        ?.let { (it as? Outcome.Success)?.data }
        .orEmpty()
    entries.forEach { if (it.symbol in codes) names.putIfAbsent(it.symbol, it.name) }
}
