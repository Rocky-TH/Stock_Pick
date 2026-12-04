package com.stockpick.app.di

import com.stockpick.app.storage.StockDatabase
import com.stockpick.data.market.intraday.DbIntradaySource
import com.stockpick.data.market.intraday.EastmoneyIntradaySource
import com.stockpick.data.market.northbound.DbNorthboundSource
import com.stockpick.data.market.northbound.EastmoneyNorthboundSource
import com.stockpick.data.market.store.SyncStateStore
import com.stockpick.domain.market.spi.IntradaySource
import com.stockpick.domain.market.spi.NorthboundSource
import com.stockpick.domain.market.spi.QuoteTransport
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 明细数据的装配：分时、北向持股、同步状态。
 *
 * 三者都是「本地库 + 一个远端源」的组合，和行情源路由互不相干，单独成模块；
 * 库在 [MarketModule] 里已经建好，这里只负责按库优先的顺序把包装接起来。
 */
@Module
@InstallIn(SingletonComponent::class)
object MarketStoreModule {
    /** 分时：先查库，盘中按 60 秒 TTL 补抓，收盘后当天数据永久命中。 */
    @Provides
    @Singleton
    fun intradaySource(
        database: StockDatabase,
        transport: QuoteTransport,
    ): IntradaySource = DbIntradaySource(
        store = database,
        remote = EastmoneyIntradaySource(transport),
    )

    /** 北向个股持股（季度口径）：同一报告期只抓一次。 */
    @Provides
    @Singleton
    fun northboundSource(
        database: StockDatabase,
        transport: QuoteTransport,
    ): NorthboundSource = DbNorthboundSource(
        store = database,
        remote = EastmoneyNorthboundSource(transport),
    )

    /** 定时同步的「上次同步时间」落同一张库，避免再开一个文件。 */
    @Provides
    @Singleton
    fun syncStateStore(database: StockDatabase): SyncStateStore = database
}