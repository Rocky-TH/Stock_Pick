package com.stockpick.app.sync

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.SyncStateStore
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.model.NorthboundSnapshot
import com.stockpick.domain.market.model.SyncReport
import com.stockpick.domain.market.spi.IntradaySource
import com.stockpick.domain.market.spi.NorthboundSource
import com.stockpick.domain.market.spi.StockProfileSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 定时同步：把「股票池 + 持仓 + 自选」用到的股票数据补齐到本地库。
 *
 * 三条线都遵循同一个原则——**先把库里有的用掉，只补缺的/过期的**：
 *
 * 1. 档案（价格/市值/换手率/量额…）：库内 15 分钟内更新过的行跳过；
 * 2. 分时：库里已有最近交易日且不在盘中 → 直接用；盘中按 60 秒 TTL 刷新；
 * 3. 北向持股：季度口径，同报告期只抓一次，非标的记空标记不再问。
 *
 * 单轮最多处理 [MAX_SYMBOLS] 只、分时 [MAX_INTRADAY]、北向 [MAX_NORTHBOUND]，
 * 避免一次同步打出去几百个请求。
 */
@Singleton
class MarketSyncService @Inject constructor(
    private val manage: ManageRepository,
    private val profiles: StockProfileSource,
    private val intraday: IntradaySource,
    private val northbound: NorthboundSource,
    private val syncState: SyncStateStore,
) {

    suspend fun sync(force: Boolean = false): SyncReport = withContext(Dispatchers.IO) {
        val codes = resolveCodes()
        if (codes.isEmpty()) return@withContext SyncReport(at = System.currentTimeMillis())

        val profileFetched = when (
            val result = profiles.snapshot(
                codes = codes,
                force = force,
                freshWithinMs = if (force) 0L else PROFILE_FRESH_MS,
            )
        ) {
            is Outcome.Success -> result.data.fetched
            is Outcome.Failure -> 0
        }

        val intradayReport = pull(codes.take(MAX_INTRADAY)) { code -> intraday.series(code, force) }
        val northboundReport = pull(codes.take(MAX_NORTHBOUND)) { code ->
            northbound.holdings(listOf(code), force)
        }

        val now = System.currentTimeMillis()
        syncState.markSync(now)
        SyncReport(
            symbols = codes.size,
            profilesFetched = profileFetched,
            intradayCached = intradayReport.cached,
            intradayFetched = intradayReport.fetched,
            northboundCached = northboundReport.cached,
            northboundFetched = northboundReport.fetched,
            failed = intradayReport.failed + northboundReport.failed,
            at = now,
        )
    }

    /** 并发 4 路拉取单项数据，统计命中/新抓/失败，不因单只失败中断整轮。 */
    private suspend fun pull(
        codes: List<String>,
        fetch: suspend (String) -> Outcome<*>,
    ): PullResult = coroutineScope {
        val limit = Semaphore(CONCURRENCY)
        val results = codes.map { code ->
            async { limit.withPermit { runCatching { fetch(code) }.getOrNull() } }
        }.awaitAll()
        var cached = 0
        var fetched = 0
        var failed = 0
        results.forEach { outcome ->
            when (outcome) {
                null -> failed++
                is Outcome.Failure -> failed++
                is Outcome.Success -> if (fromCache(outcome.data)) cached++ else fetched++
            }
        }
        PullResult(cached, fetched, failed)
    }

    /** 从返回对象上读「是否来自库」；分时与北向的结构不同，用 when 分开。 */
    private fun fromCache(data: Any?): Boolean = when (data) {
        is IntradaySeries -> data.fromCache
        is NorthboundSnapshot -> data.fromCache > 0
        else -> false
    }

    private fun resolveCodes(): List<String> {
        val snapshot = manage.state.value
        return (
            snapshot.pools.flatMap { it.symbols } +
                snapshot.holdings.map { it.symbol } +
                WATCHLIST
            ).distinct().take(MAX_SYMBOLS)
    }

    private data class PullResult(val cached: Int, val fetched: Int, val failed: Int)

    companion object {
        /** 档案超过 15 分钟算旧；与 WorkManager 的周期一致。 */
        const val PROFILE_FRESH_MS = 15 * 60 * 1000L
        const val MAX_SYMBOLS = 300
        const val MAX_INTRADAY = 80
        const val MAX_NORTHBOUND = 40
        private const val CONCURRENCY = 4

        /** 没有自建池时也要有东西可同步，沿用行情页的默认自选。 */
        val WATCHLIST = listOf(
            "600519.SH", "000001.SZ", "300750.SZ", "601318.SH", "000858.SZ",
            "002594.SZ", "600036.SH", "601899.SH", "000725.SZ", "300059.SZ",
        )
    }
}