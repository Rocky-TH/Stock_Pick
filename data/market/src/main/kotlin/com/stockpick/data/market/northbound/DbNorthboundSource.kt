package com.stockpick.data.market.northbound

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.NorthboundStore
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.NorthboundSnapshot
import com.stockpick.domain.market.spi.NorthboundSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 库优先的北向持股来源。
 *
 * 北向个股口径是季度报告期数据，一个季度才变一次：
 * 库里已有的代码一律不联网；只有「从未查过」或 [force] 才批量去问。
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
            val missing = if (force) codes else codes.filterNot { cached.containsKey(it) }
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
                        fetched = rows.count { it.reportDate.isNotBlank() }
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
}