package com.stockpick.app.sync

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.intraday.TradingCalendar
import com.stockpick.data.market.store.SyncStateStore
import com.stockpick.domain.manage.model.ManageSnapshot
import com.stockpick.domain.manage.repository.ManageRepository
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.model.NorthboundSnapshot
import com.stockpick.domain.market.model.PoolScope
import com.stockpick.domain.market.model.SyncReport
import com.stockpick.domain.market.model.SyncScope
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
 * 1. 档案（价格/市值/换手率/PE/PB…）：库内 15 分钟内更新过的行跳过；
 * 2. 分时：**只同步「保留本地数据」开关打开的股票池**；盘中按 60 秒 TTL 刷新，收盘后当天命中；
 *    关掉开关的池，其分时会在本轮被清掉；
 * 3. 北向持股：**每个交易日刷新一次**并落库，同一天后续轮次走缓存。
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

    @Suppress("LongMethod") // 一轮同步的三条线放在一起才能看清「谁先谁后、谁共享同一批代码」
    suspend fun sync(force: Boolean = false): SyncReport = withContext(Dispatchers.IO) {
        val snapshot = manage.state.value
        val codes = resolveCodes(snapshot)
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

        val plan = SyncScope.plan(snapshot.pools.map { it.scope() }, MAX_INTRADAY)
        if (plan.purgeCodes.isNotEmpty()) intraday.purge(plan.purgeCodes)
        val intradayReport = pull(plan.intradayCodes.take(MAX_INTRADAY)) { code -> intraday.series(code, force) }

        val now = System.currentTimeMillis()
        val today = TradingCalendar.localNow(now).toLocalDate().toEpochDay()
        val firstToday = force || syncState.northboundRefreshDay() != today
        val northboundReport = pull(codes.take(MAX_NORTHBOUND)) { code ->
            northbound.holdings(listOf(code), force)
        }
        if (firstToday && northboundReport.failed < northboundReport.cached + northboundReport.fetched) {
            syncState.markNorthboundRefreshDay(today)
        }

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
            intradayPurged = plan.purgeCodes.size,
            intradayPools = plan.keptPools,
            excludedPools = plan.droppedPools,
            northboundDailyRefreshed = firstToday,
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

    /** 档案与北向按「池 + 持仓 + 自选」取；自选留着，保证没建池时行情页也有数据可看。 */
    private fun resolveCodes(snapshot: ManageSnapshot): List<String> = (
        snapshot.pools.flatMap { it.symbols } +
            snapshot.holdings.map { it.symbol } +
            WATCHLIST
        ).distinct().take(MAX_SYMBOLS)

    private fun com.stockpick.domain.manage.model.StockPool.scope(): PoolScope =
        PoolScope(id = id, name = name, symbols = symbols, keepLocalData = keepLocalData)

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