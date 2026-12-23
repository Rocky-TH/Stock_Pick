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
 * 1. 打开「搜索添加」先查库，**库里有完整清单就用库，不联网**；
 * 2. 库是空的（首次安装且种子也没导入、或用户清过库）才走网络；
 * 3. 库**明显不完整**（少于 [minComplete] 只，通常是上次翻页被服务器掐断留下的半份）也重拉一次，
 *    否则那半份清单会被永久沿用——表现就是"某只票永远搜不到"；
 * 4. [force] = 界面上的「刷新清单」，此时忽略库、重新拉一份并整表覆盖。
 *
 * 库里只存一份全 A（沪 + 深），深市口径按 `.SZ` 现筛，避免两份数据不同步。
 */
class PersistentUniverse(
    private val store: UniverseStore,
    private val network: UniverseSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val minComplete: Int = MIN_COMPLETE,
) : StockUniverse {

    override suspend fun list(scope: UniverseScope, force: Boolean): Outcome<List<UniverseEntry>> =
        withContext(Dispatchers.IO) {
            val rows = store.readAll()
            if (!force && rows.size >= minComplete) {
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

    private companion object {
        /** 全 A 当前 5200 只上下；低于这个数就是半份清单，宁可重拉也不将就用。 */
        const val MIN_COMPLETE = 4000
    }
}
