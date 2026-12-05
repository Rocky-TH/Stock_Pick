package com.stockpick.data.market.intraday

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.IntradayStore
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.spi.IntradaySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 库优先的分时来源：
 *
 * - 库里已有「最近一个交易日」的数据，且当前不在交易时段 → 直接返回，**永不重抓**；
 * - 交易时段内命中同一交易日的库数据 → 只在 [LIVE_TTL_MS] 内复用，
 *   超过就重抓一次（分时是最需要「新」的数据，不能整段缓存）；
 * - 抓取失败时退回库里的旧序列，没有旧数据才报错。
 *
 * [keep] 决定这只票的分时能不能进本地库：股票池关掉「保留本地数据」后，
 * 详情页临时抓的分时也只用于本次展示，既不入库、也不再读旧库，
 * 避免「关了开关，翻一下详情又悄悄存回来」。
 */
class DbIntradaySource(
    private val store: IntradayStore,
    private val remote: IntradaySource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val keep: (String) -> Boolean = { true },
) : IntradaySource {

    override suspend fun series(symbol: String, force: Boolean): Outcome<IntradaySeries> =
        withContext(Dispatchers.IO) {
            val persist = keep(symbol)
            val stored = if (persist) store.readSeries(symbol) else null
            if (!force && stored != null && fresh(stored)) {
                return@withContext Outcome.Success(stored.copy(fromCache = true))
            }
            when (val result = remote.series(symbol, force)) {
                is Outcome.Failure -> {
                    if (stored != null) {
                        Outcome.Success(stored.copy(fromCache = true))
                    } else {
                        result
                    }
                }
                is Outcome.Success -> {
                    val series = result.data.copy(fetchedAt = clock(), fromCache = false)
                    if (persist) {
                        store.writeSeries(series)
                        val pruneBefore = TradingCalendar.localNow(clock()).toLocalDate()
                            .minusDays(KEEP_DAYS).toString()
                        store.pruneIntraday(pruneBefore)
                    }
                    Outcome.Success(series)
                }
            }
        }

    /** 股票池关掉「保留本地数据」时清掉该池的分时；下次打开详情会重新联网补。 */
    override suspend fun purge(codes: List<String>) = withContext(Dispatchers.IO) {
        if (codes.isEmpty()) return@withContext
        store.deleteSeries(codes)
    }

    /** 最近交易日的数据 + 非交易时段 = 永久新鲜；交易时段内按 TTL 判。 */
    private fun fresh(stored: IntradaySeries): Boolean {
        val now = clock()
        if (stored.tradeDate != TradingCalendar.dateText(now)) return false
        if (!TradingCalendar.isOpen(now)) return true
        return now - stored.fetchedAt < LIVE_TTL_MS
    }

    companion object {
        /** 盘中同一只票的分时最多 60 秒复用一次。 */
        const val LIVE_TTL_MS = 60_000L

        /** 分时只留最近 5 个自然日够用，避免分钟级数据把库撑大。 */
        const val KEEP_DAYS = 5L
    }
}