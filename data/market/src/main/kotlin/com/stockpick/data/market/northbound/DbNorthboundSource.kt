package com.stockpick.data.market.northbound

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.intraday.TradingCalendar
import com.stockpick.data.market.store.NorthboundStore
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.NorthboundSnapshot
import com.stockpick.domain.market.spi.NorthboundSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * 库优先的北向持股来源。
 *
 * 两层新鲜度：
 * 1. **当日**：库里的行如果是今天抓的，本轮不再请求；跨到新的交易日就整批刷新一次
 *    （对应「北向数据每天获取并本地保存」）；
 * 2. **报告期**：个股口径是季度持股，同一报告期内数据不变，刷新只是重新确认一遍。
 *
 * 查过但无持股的标的会存空标记，避免每次同步都重复无效请求。
 */
class DbNorthboundSource(
    private val store: NorthboundStore,
    private val remote: NorthboundSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : NorthboundSource {

    override suspend fun holdings(codes: List<String>, force: Boolean): Outcome<NorthboundSnapshot> =
        withContext(Dispatchers.IO) {
            if (codes.isEmpty()) return@withContext Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0))
            val cached = store.readHoldings(codes).toMutableMap()
            val missing = if (force) codes else codes.filter { stale(cached[it]) }
            var fetched = 0
            if (missing.isNotEmpty()) {
                when (val result = remote.holdings(missing, true)) {
                    is Outcome.Failure -> if (cached.isEmpty()) return@withContext result
                    is Outcome.Success -> {
                        val at = clock()
                        val rows = result.data.holdings.map { it.copy(fetchedAt = at) }
                        if (rows.isNotEmpty()) {
                            store.writeHoldings(rows)
                            rows.forEach { cached[it.symbol] = it }
                        }
                        fetched = rows.size
                    }
                }
            }
            val valid = codes.mapNotNull { code -> cached[code]?.takeIf { it.reportDate.isNotBlank() } }
            Outcome.Success(
                NorthboundSnapshot(
                    holdings = valid,
                    fromCache = (valid.size - fetched).coerceAtLeast(0),
                    fetched = fetched,
                ),
            )
        }

    /** 没有这行、或这行不是今天抓的，都需要重新问一次。 */
    private fun stale(row: NorthboundHolding?): Boolean {
        if (row == null) return true
        val today = TradingCalendar.localNow(clock()).toLocalDate()
        val fetchedDay = Instant.ofEpochMilli(row.fetchedAt).atZone(ZONE).toLocalDate()
        return fetchedDay != today
    }

    private companion object {
        val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    }
}