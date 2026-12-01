package com.stockpick.domain.strategy.spi

import com.stockpick.core.common.Outcome
import com.stockpick.domain.strategy.model.CacheStats
import com.stockpick.domain.strategy.model.KlineSeries

/**
 * 历史日线端口。与实时报价分开：报价走 [com.stockpick.domain.market.spi.MarketDataSource]，
 * 历史 K 线走这里，策略引擎只依赖本端口，不关心是东财还是别的源。
 *
 * 日线同时是"交易数据缓存"的数据源：实现可以在本地落盘，下次运行直接读盘，
 * 这样策略离线也能跑整池，不必每次都打外部行情通道。
 */
interface KlineSource {
    /**
     * 取 [code]（`600519.SH` 形式）最近 [limit] 根日线。
     * [refresh] 为 true 时忽略本地缓存。
     */
    suspend fun daily(code: String, limit: Int = DEFAULT_LIMIT, refresh: Boolean = false): Outcome<KlineSeries>

    /**
     * 把内存里攒着的新日线落盘。批跑（几百上千只）时逐只重写整个缓存文件是 O(n²) 写放大，
     * 因此缓存实现可以攒批，由调用方在一批结束时统一落盘。默认无操作。
     */
    suspend fun flush() = Unit

    /** 缓存统计：覆盖只数、最新交易日、占用字节、命中/未命中计数。没有缓存的实现返回空统计。 */
    fun stats(): CacheStats = CacheStats()

    /** 清空本地缓存，下次运行重新补抓。 */
    suspend fun clearCache() = Unit

    /**
     * 只用本地缓存取日线，不发网络请求；未命中返回 null。
     * 「仅用缓存」模式靠它跑整池，取不到的票计入失败而不去打扰外部通道。
     */
    suspend fun cachedOnly(code: String): KlineSeries? = null

    companion object {
        const val DEFAULT_LIMIT = 90
    }
}
