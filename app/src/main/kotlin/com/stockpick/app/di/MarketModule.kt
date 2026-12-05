package com.stockpick.app.di

import android.content.Context
import com.stockpick.core.network.OkHttpQuoteTransport
import com.stockpick.data.market.adapter.eastmoney.EastmoneySource
import com.stockpick.data.market.adapter.sina.SinaSource
import com.stockpick.data.market.adapter.tencent.TencentSource
import com.stockpick.data.market.adapter.xueqiu.XueqiuSource
import com.stockpick.app.manage.XueqiuCookieStore
import com.stockpick.data.market.store.JsonSourceHealthStore
import com.stockpick.data.market.kline.CachingKlineSource
import com.stockpick.data.market.kline.EastmoneyKlineSource
import com.stockpick.data.market.kline.KlineCache
import com.stockpick.data.market.kline.SinaKlineSource
import com.stockpick.data.market.kline.TencentKlineSource
import com.stockpick.app.storage.StockDatabase
import com.stockpick.data.market.profile.DbProfileSource
import com.stockpick.data.market.profile.EastmoneyProfileSource
import com.stockpick.data.market.profile.ProfileCache
import com.stockpick.data.market.universe.PersistentUniverse
import com.stockpick.data.market.universe.SeedUniverse
import com.stockpick.data.market.universe.UniverseCache
import com.stockpick.data.market.universe.UniverseNetwork
import com.stockpick.domain.market.spi.StockProfileSource
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.strategy.spi.KlineSource
import com.stockpick.domain.market.router.RouterDependencies
import com.stockpick.domain.market.router.SourceRouter
import com.stockpick.domain.market.scoring.HealthRecorder
import com.stockpick.domain.market.scoring.SourceScorer
import com.stockpick.domain.market.spi.MarketDataSource
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.SourceHealthStore
import com.stockpick.domain.market.spi.StockUniverse
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * 行情块装配：先把 3 个免鉴权源接进来，雪球因需 Cookie 暂不注册。
 * 新增平台只需在这里加一个适配器，路由与打分逻辑不动。
 */
@Module
@InstallIn(SingletonComponent::class)
object MarketModule {
    @Provides
    @Singleton
    fun quoteTransport(): QuoteTransport = OkHttpQuoteTransport.createDefault()

    @Provides
    @Singleton
    fun sources(
        @ApplicationContext context: Context,
        transport: QuoteTransport,
    ): List<@JvmSuppressWildcards MarketDataSource> {
        val cookieFile = File(File(context.filesDir, "market"), XUEQIU_COOKIE_FILE)
        val xueqiuCookie: () -> String? = {
            runCatching { cookieFile.takeIf { it.isFile }?.readText()?.trim()?.ifBlank { null } }.getOrNull()
        }
        return listOf(
            TencentSource(transport),
            EastmoneySource(transport),
            SinaSource(transport),
            XueqiuSource(transport, xueqiuCookie),
        )
    }

    @Provides
    @Singleton
    fun healthStore(@ApplicationContext context: Context): SourceHealthStore =
        JsonSourceHealthStore.create(File(File(context.filesDir, "market"), JsonSourceHealthStore.FILE_NAME))

    /** 股票数据的本地库：档案表 + 全 A 清单表，旧 JSON 缓存与出厂种子在首次打开时灌入。 */
    @Provides
    @Singleton
    fun stockDatabase(@ApplicationContext context: Context): StockDatabase {
        val market = File(context.filesDir, "market")
        return StockDatabase(
            context = context,
            legacyProfiles = File(market, ProfileCache.FILE_NAME),
            legacyUniverse = File(market, UniverseCache.FILE_NAME),
            seed = readSeedUniverse(context),
        )
    }

    /** 「搜索添加」的候选清单：先查本地库，库空才联网（东财 → 新浪 → 出厂种子）。 */
    @Provides
    @Singleton
    fun stockUniverse(
        database: StockDatabase,
        transport: QuoteTransport,
        @ApplicationContext context: Context,
    ): StockUniverse = PersistentUniverse(
        store = database,
        network = UniverseNetwork(transport, readSeedUniverse(context)),
    )

    /** 出厂清单种子很小（约 190 KB），装配时读一次即可；缺文件时按空清单处理。 */
    private fun readSeedUniverse(context: Context): List<UniverseEntry> =
        runCatching {
            context.assets.open(SEED_ASSET).use { SeedUniverse.parse(it.reader().readText()) }
        }.getOrDefault(emptyList())

    /**
     * 历史日线 + 交易数据缓存：腾讯优先、新浪次之、东财兜底，按代码落盘。
     *
     * 源链是「谁能出数就用谁」：腾讯偶尔被 WAF 拦、东财在部分网络直接断连，
     * 多挂一环新浪后，任一环可用就能把日线补上。
     */
    @Provides
    @Singleton
    fun klineSource(
        @ApplicationContext context: Context,
    ): KlineSource {
        val transport = OkHttpQuoteTransport.createForHistory()
        return CachingKlineSource(
            sources = listOf(
                TencentKlineSource(transport),
                SinaKlineSource(transport),
                EastmoneyKlineSource(transport),
            ),
            cache = KlineCache(File(File(context.filesDir, "market"), CachingKlineSource.CACHE_DIR)),
        )
    }

    /** 雪球 Cookie 的读写入口，管理页与源适配器共用同一个文件。 */
    @Provides
    @Singleton
    fun xueqiuCookieStore(@ApplicationContext context: Context): XueqiuCookieStore =
        XueqiuCookieStore(File(File(context.filesDir, "market"), XueqiuCookieStore.FILE_NAME))

    /** 个股行情档案（价格/市值/行业/换手率/量额…）：本地库优先，库里没有或过期的才打东财补抓。 */
    @Provides
    @Singleton
    fun stockProfiles(
        database: StockDatabase,
        transport: QuoteTransport,
    ): StockProfileSource = DbProfileSource(
        fetcher = EastmoneyProfileSource(transport),
        store = database,
    )

    @Provides
    @Singleton
    fun sourceRouter(
        sources: List<@JvmSuppressWildcards MarketDataSource>,
        store: SourceHealthStore,
    ): SourceRouter {
        val clock: () -> Long = System::currentTimeMillis
        return SourceRouter(
            deps = RouterDependencies(
                sources = sources,
                recorder = HealthRecorder(clock),
                scorer = SourceScorer(clock = clock),
                store = store,
                clock = clock,
            ),
        )
    }
}

/** 雪球登录态 Cookie 文件：`filesDir/market/xueqiu_cookie.txt`，不入仓库、不打日志。 */
private const val XUEQIU_COOKIE_FILE = "xueqiu_cookie.txt"

/** 出厂全 A 代码表快照：随 APK 打包，在线清单全部不可用时兜底。 */
private const val SEED_ASSET = "universe_seed.json"
