package com.stockpick.data.market.universe

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.UniverseStore
import com.stockpick.domain.market.spi.StockUniverse
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地库优先的全 A 清单：
 *
 * 1. 打开「搜索添加」先查库，**库里有多少就用多少，不联网**；
 * 2. 只有库是空的（首次安装且种子也没导入、或用户清过库）才走网络；
 * 3. [force] = 界面上的「刷新档案」，此时忽略库、重新拉一份并整表覆盖。
 *
 * 库里只存一份全 A（沪 + 深），深市口径按 `.SZ` 现筛，避免两份数据不同步。
 */
class PersistentUniverse(
    private val store: UniverseStore,
    private val network: UniverseSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : StockUniverse {

    override suspend fun list(scope: UniverseScope, force: Boolean): Outcome<List<UniverseEntry>> =
        withContext(Dispatchers.IO) {
            val rows = store.readAll()
            if (!force && rows.isNotEmpty()) {
                return@withContext Outcome.Success(rows.map { UniverseEntry(it.symbol, it.name) }.filter(scope))
            }
            when (val fetched = network.fetch(UniverseScope.ALL_A)) {
                is Outcome.Success -> {
                    store.replaceAll(fetched.data, clock())
                    Outcome.Success(fetched.data.filter(scope))
                }
                is Outcome.Failure -> {
                    val stored = rows.map { UniverseEntry(it.symbol, it.name) }
                    if (rows.isEmpty()) fetched else Outcome.Success(stored.filter(scope))
                }
            }
        }

    private fun List<UniverseEntry>.filter(scope: UniverseScope): List<UniverseEntry> = when (scope) {
        UniverseScope.ALL_A -> this
        UniverseScope.SZSE -> filter { it.symbol.endsWith(".SZ") }
    }
}
