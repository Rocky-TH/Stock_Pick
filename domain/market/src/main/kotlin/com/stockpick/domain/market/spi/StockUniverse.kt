package com.stockpick.domain.market.spi

import com.stockpick.core.common.Outcome

/** 范围池的取数口径：全 A 股（沪深）或仅深市（深主板 + 创业板）。 */
enum class UniverseScope {
    ALL_A,
    SZSE,
}

/** 一只成分股：归一后的代码 + 简称。 */
data class UniverseEntry(val symbol: String, val name: String)

/**
 * 上市范围提供方：内置股票池的"真实成分股"由它给出，带本地缓存时不必每次联网。
 * 实现放在 `:data:*`，管理域只依赖这个接口。
 */
interface StockUniverse {
    suspend fun list(scope: UniverseScope, force: Boolean = false): Outcome<List<UniverseEntry>>
}
