package com.stockpick.data.market.store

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
