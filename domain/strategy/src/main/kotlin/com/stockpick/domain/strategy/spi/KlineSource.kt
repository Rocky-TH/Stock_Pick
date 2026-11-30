package com.stockpick.domain.strategy.spi

import com.stockpick.core.common.Outcome
import com.stockpick.domain.strategy.model.KlineSeries

/**
 * 历史日线端口。与实时报价分开：报价走 [com.stockpick.domain.market.spi.MarketDataSource]，
 * 历史 K 线走这里，策略引擎只依赖本端口，不关心是东财还是别的源。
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

    companion object {
        const val DEFAULT_LIMIT = 90
    }
}
