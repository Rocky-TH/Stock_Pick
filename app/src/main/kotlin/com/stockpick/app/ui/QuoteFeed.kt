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

/** 行情范围：全部 A 股（大范围分批加载）。 */
internal const val SCOPE_ALL = "all"

/** 行情范围：内置的 10 只默认自选（没有自建池时的兜底）。 */
internal const val SCOPE_WATCH = "watch"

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
 * 自选池直接用池内代码（名称从全市场清单补齐，取不到就退回显示代码）；
 * 内置池与「全部A股」走交易所清单；「默认自选」用内置的 10 只。
 */
internal suspend fun resolveScope(
    universe: com.stockpick.domain.market.spi.StockUniverse,
    scopeId: String,
    pools: List<StockPool>,
): ResolvedScope {
    if (scopeId == SCOPE_WATCH) return ResolvedScope(DEFAULT_WATCHLIST, emptyMap(), null)
    val pool = pools.firstOrNull { it.id == scopeId }
    if (pool != null && pool.kind == PoolKind.CUSTOM) {
        if (pool.symbols.isEmpty()) return ResolvedScope(emptyList(), emptyMap(), null)
        val names = runCatching { universe.list(UniverseScope.ALL_A) }.getOrNull()
            ?.let { (it as? Outcome.Success)?.data }
            .orEmpty()
            .associate { it.symbol to it.name }
            .filterKeys { it in pool.symbols }
        return ResolvedScope(pool.symbols, names, null)
    }
    val scope = if (pool?.kind == PoolKind.SZ_ONLY) UniverseScope.SZSE else UniverseScope.ALL_A
    val entries = runCatching { universe.list(scope) }.getOrNull()
        ?.let { (it as? Outcome.Success)?.data }
        .orEmpty()
    if (entries.isEmpty()) {
        return ResolvedScope(emptyList(), emptyMap(), "股票清单取不到：检查网络后切到别的范围再切回来")
    }
    return ResolvedScope(entries.map { it.symbol }, entries.associate { it.symbol to it.name }, null)
}
