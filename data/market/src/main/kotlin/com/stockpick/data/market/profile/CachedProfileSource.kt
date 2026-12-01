package com.stockpick.data.market.profile

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.market.model.ProfileSnapshot
import com.stockpick.domain.market.model.ProfileStats
import com.stockpick.domain.market.spi.StockProfileSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 带缓存的档案来源：半小时内直接读 `profiles.json`，过期才重新抓；
 * 抓取失败时退到旧缓存（筛选依据宁可旧一点，也不能让「添加股票」整页不可用）。
 */
class CachedProfileSource(
    private val primary: EastmoneyProfileSource,
    private val cache: ProfileCache,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = TTL_MS,
) : StockProfileSource {

    /** 一次抓取后的合并结果：全量条目、快照时间、本次现抓条数。 */
    private class Filled(val entries: Map<String, ProfileCache.Entry>, val at: Long, val fetched: Int)

    override suspend fun snapshot(
        codes: List<String>,
        force: Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Outcome<ProfileSnapshot> = withContext(Dispatchers.IO) {
        if (codes.isEmpty()) return@withContext Outcome.Failure(AppError.InvalidConfig("codes", "empty"))
        val cached = cache.load()
        val base = cached?.entries.orEmpty()
        val stale = staleCodes(codes, base, force)
        val filled = if (stale.isEmpty()) {
            Filled(base, cached?.fetchedAt ?: 0L, 0)
        } else {
            refresh(stale, base, cached?.fetchedAt ?: 0L, onProgress) ?: return@withContext emptyFailure()
        }
        val profiles = codes.mapNotNull { code -> filled.entries[code]?.toProfile(code) }
        if (profiles.isEmpty()) return@withContext emptyFailure()
        Outcome.Success(
            ProfileSnapshot(
                profiles = profiles,
                fetchedAt = filled.at,
                fromCache = (profiles.size - filled.fetched).coerceAtLeast(0),
                fetched = filled.fetched,
            ),
        )
    }

    /** 缓存里缺失或超过 TTL 的代码才需要联网；[force] 时全部重抓。 */
    private fun staleCodes(
        codes: List<String>,
        entries: Map<String, ProfileCache.Entry>,
        force: Boolean,
    ): List<String> {
        if (force) return codes
        val now = clock()
        return codes.filterNot { code -> entries[code]?.let { now - it.fetchedAt in 0..ttlMs } == true }
    }

    /** 抓取 → 合并 → 落盘；失败时若已有旧缓存则沿用，否则返回 null。 */
    @Suppress("LongParameterList") // 一条抓取流水线的输入，打包成对象只为通过阈值
    private suspend fun refresh(
        stale: List<String>,
        base: Map<String, ProfileCache.Entry>,
        baseAt: Long,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Filled? = when (val result = primary.fetch(stale, onProgress)) {
        is Outcome.Failure -> if (base.isEmpty()) null else Filled(base, baseAt, 0)
        is Outcome.Success -> {
            val at = clock()
            val entries = base + result.data.associate { profile ->
                profile.symbol to ProfileCache.Entry(
                    name = profile.name,
                    price = profile.price,
                    marketCap = profile.marketCap,
                    floatMarketCap = profile.floatMarketCap,
                    industry = profile.industry,
                    fetchedAt = at,
                )
            }
            cache.save(ProfileCache.Snapshot(at, entries))
            Filled(entries, at, result.data.size)
        }
    }

    private fun emptyFailure() = Outcome.Failure(AppError.DataUnavailable(null, "profile: empty"))

    override suspend fun stats(): ProfileStats = withContext(Dispatchers.IO) { cache.stats() }

    override suspend fun clear() = withContext(Dispatchers.IO) { cache.clear() }

    companion object {
        const val FILE_NAME = "profiles.json"

        /** 市值与行业日内变化小，价格半小时刷新一次足够用于筛选。 */
        const val TTL_MS = 30L * 60 * 1000
    }
}
