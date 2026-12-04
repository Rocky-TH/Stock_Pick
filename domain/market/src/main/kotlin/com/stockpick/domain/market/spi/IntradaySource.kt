package com.stockpick.domain.market.spi

import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.model.NorthboundSnapshot

/**
 * 分时数据来源：给定代码，返回该股最近一个交易日的分钟序列。
 *
 * 实现方负责「先查库、库不够新才联网」，调用方只关心拿到的序列。
 */
interface IntradaySource {
    suspend fun series(symbol: String, force: Boolean = false): Outcome<IntradaySeries>

    /**
     * 清掉这些代码的本地分时。
     *
     * 股票池关掉「保留本地数据」后由定时同步调用；默认空实现，
     * 纯网络实现（不落库的）不必关心。
     */
    suspend fun purge(codes: List<String>) = Unit
}

/**
 * 北向资金（沪深港通）个股持股来源。
 *
 * 自 2024-08 起交易所不再披露实时净买入，个股口径改为季度持股，
 * 因此这里返回的是「报告期 + 持股数/占比」，实现方按报告期判断是否需要重抓。
 */
interface NorthboundSource {
    suspend fun holdings(codes: List<String>, force: Boolean = false): Outcome<NorthboundSnapshot>
}