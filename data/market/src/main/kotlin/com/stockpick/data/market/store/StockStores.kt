package com.stockpick.data.market.store

import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.ProfileStats
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.UniverseEntry

/** 库里的行情档案：档案字段 + 该行的写入时间。 */
data class StoredProfile(val profile: StockProfile, val updatedAt: Long)

/**
 * 行情档案的本地库接口。
 *
 * 只约定「怎么读、怎么整批写」，SQL/表结构由实现方（`:app` 的 SQLite）决定，
 * 这样档案来源本身能在纯 JVM 单测里跑。
 */
interface ProfileStore {
    fun read(codes: Collection<String>): Map<String, StoredProfile>

    fun write(profiles: Collection<StockProfile>, at: Long)

    fun stats(): ProfileStats

    fun clear()
}

/** 本地全 A 清单库里的一行：代码 + 名称 + 写入时间。 */
data class UniverseRow(val symbol: String, val name: String, val updatedAt: Long)

/**
 * 全 A 清单的本地库接口。
 *
 * 清单只存一份（沪 + 深），深市口径由调用方按 `.SZ` 后缀筛；
 * 这样「刷新清单」只需写一次，不需要同时维护两份。
 */
interface UniverseStore {
    fun readAll(): List<UniverseRow>

    fun replaceAll(entries: Collection<UniverseEntry>, at: Long)

    /** 库里的清单条数，0 表示还没写过（首次安装或清库后）。 */
    fun covered(): Int

    /** 最近一次写入时间，0 表示空库。 */
    fun latestAt(): Long
}

/**
 * 分时数据的本地库接口。
 *
 * 每只股票只保留最近一个交易日的分钟序列（约 241 行），
 * 旧的交易日由实现方按日期清理，避免库无限增长。
 */
interface IntradayStore {
    /** 取该股最近一个交易日的序列；库里没有返回 null。 */
    fun readSeries(symbol: String): IntradaySeries?

    fun writeSeries(series: IntradaySeries)

    /** 有分时数据的股票只数。 */
    fun intradayCovered(): Int

    /** 清掉 [beforeDate]（含）之前的分时，日期格式 `yyyy-MM-dd`。 */
    fun pruneIntraday(beforeDate: String)

    /** 按代码整只清空分时（股票池关掉「保留本地数据」时用）。 */
    fun deleteSeries(codes: Collection<String>)

    fun clearIntraday()
}

/** 北向个股持股的本地库接口（季度口径，按 `symbol` 唯一）。 */
interface NorthboundStore {
    fun readHoldings(codes: Collection<String>): Map<String, NorthboundHolding>

    fun writeHoldings(holdings: Collection<NorthboundHolding>)

    fun holdingsCovered(): Int

    fun clearHoldings()
}

/** 同步状态：最近一次成功同步的时间，供界面显示与判断是否需要补跑。 */
interface SyncStateStore {
    fun lastSyncAt(): Long

    fun markSync(at: Long)

    /** 北向上次做「当日刷新」的日期（epochDay），0 表示从没刷过。 */
    fun northboundRefreshDay(): Long

    fun markNorthboundRefreshDay(epochDay: Long)
}
