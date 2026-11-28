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

    companion object {
        const val DEFAULT_LIMIT = 90
    }
}
