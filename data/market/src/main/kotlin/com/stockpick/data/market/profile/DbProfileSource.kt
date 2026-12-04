package com.stockpick.data.market.profile

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.ProfileStore
import com.stockpick.data.market.store.StoredProfile
import com.stockpick.domain.market.model.ProfileSnapshot
import com.stockpick.domain.market.model.ProfileStats
import com.stockpick.domain.market.model.StockProfile
import com.stockpick.domain.market.spi.StockProfileSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地库优先的档案来源：
 *
 * 1. 先按代码查本地库（SQLite），**库里有的直接返回，一律不联网**；
 * 2. 只把库里没有（或超过 [freshWithinMs] 未更新）的代码送去抓；
 * 3. 抓到的逐条写回库，下次连网络都不用碰；
 * 4. [force] 才是「全部重抓」——对应界面上的「刷新档案」。
 *
 * 代价是价格不会自动刷新，所以快照里带 `fetchedAt`（库内最近一次写入时间），
 * 由界面显示档案时间；定时同步用 [freshWithinMs] 控制「多久算旧」。
 */
class DbProfileSource(
    private val fetcher: ProfileFetcher,
    private val store: ProfileStore,
    private val clock: () -> Long = System::currentTimeMillis,
) : StockProfileSource {

    override suspend fun snapshot(
        codes: List<String>,
        force: Boolean,
        freshWithinMs: Long,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Outcome<ProfileSnapshot> = withContext(Dispatchers.IO) {
        if (codes.isEmpty()) return@withContext emptyFailure()
        val now = clock()
        val stored = store.read(codes)
        val missing = if (force) {
            codes
        } else {
            codes.filter { code -> isStale(stored[code], now, freshWithinMs) }
        }
        val entries = LinkedHashMap<String, StoredProfile>(stored)
        val fetched = if (missing.isEmpty()) {
            0
        } else {
            fetchInto(missing, entries, codes.size, onProgress)
        }
        val profiles = codes.mapNotNull { code -> entries[code]?.profile }
        if (profiles.isEmpty()) return@withContext emptyFailure()
        Outcome.Success(
            ProfileSnapshot(
                profiles = profiles,
                fetchedAt = entries.values.maxOfOrNull { it.updatedAt } ?: 0L,
                fromCache = (profiles.size - fetched).coerceAtLeast(0),
                fetched = fetched,
            ),
        )
    }

    /** 抓缺失代码 → 写库 → 合并进 [entries]；抓取失败时保留库里的旧值，不整页报废。 */
    @Suppress("LongParameterList") // 一条抓取流水线的输入，打包成对象只为过阈值
    private suspend fun fetchInto(
        missing: List<String>,
        entries: MutableMap<String, StoredProfile>,
        total: Int,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Int {
        val already = total - missing.size
        val result = fetcher.fetch(missing) { done, _ -> onProgress(already + done, total) }
        if (result is Outcome.Failure) {
            onProgress(total, total)
            return 0
        }
        val at = clock()
        val profiles = (result as Outcome.Success).data
        if (profiles.isEmpty()) return 0
        store.write(profiles, at)
        profiles.forEach { profile -> entries[profile.symbol] = StoredProfile(profile, at) }
        return profiles.size
    }

    override suspend fun stats(): ProfileStats = withContext(Dispatchers.IO) { store.stats() }

    /** 纯读库：策略筛选取换手率/PE/PB 用，不触发任何网络请求。 */
    override suspend fun cached(codes: List<String>): Map<String, StockProfile> = withContext(Dispatchers.IO) {
        if (codes.isEmpty()) return@withContext emptyMap()
        store.read(codes).mapValues { (_, stored) -> stored.profile }
    }

    /**
     * 库里这行还能不能直接用：
     *
     * - 没有这行 → 必须抓；
     * - 超过窗口没更新 → 抓；
     * - 有这行但是升级前写的老格式（没有昨收/今开） → 抓一次把新字段补齐。
     */
    private fun isStale(row: StoredProfile?, now: Long, freshWithinMs: Long): Boolean {
        if (row == null) return true
        if (!row.profile.hasQuoteDetail) return true
        return now - row.updatedAt > freshWithinMs
    }

    override suspend fun clear() = withContext(Dispatchers.IO) { store.clear() }

    private fun emptyFailure() = Outcome.Failure(AppError.DataUnavailable(null, "profile: empty"))
}
