package com.stockpick.domain.manage.model

/**
 * 一笔真实持仓：只关心"这只票我的成本是多少、什么时候建的仓"，
 * 卖出规则用它算真实盈亏，而不是拿 N 天前的收盘价假装成本。
 *
 * 不做数量与金额：本 App 是选股工具，不是账本；比例盈亏已经够判断止损/止盈。
 */
data class Holding(
    val symbol: String,
    val costPrice: Double,
    val openedAt: Long,
) {
    init {
        require(symbol.isNotBlank()) { "symbol must not be blank" }
        require(costPrice > 0.0) { "costPrice must be positive" }
        require(openedAt > 0L) { "openedAt must be positive" }
    }

    companion object {
        const val COST_LIMIT = 10_000.0
    }
}
