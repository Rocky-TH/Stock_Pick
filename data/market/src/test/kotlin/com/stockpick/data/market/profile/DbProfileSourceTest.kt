package com.stockpick.data.market.profile

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.ProfileStore
import com.stockpick.data.market.store.StoredProfile
import com.stockpick.domain.market.model.ProfileStats
import com.stockpick.domain.market.model.StockProfile
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 本地库优先的档案来源：库里有就不联网、只抓缺失、force 全量重抓。 */
@Suppress("TooManyFunctions") // 缓存命中、补抓、失败回退各一条用例，拆开就丢了对整体的印象
class DbProfileSourceTest {

    private class FakeStore(initial: Map<String, StoredProfile> = emptyMap()) : ProfileStore {
        val rows = LinkedHashMap(initial)
        var writes = 0

        override fun read(codes: Collection<String>): Map<String, StoredProfile> =
            codes.mapNotNull { code -> rows[code]?.let { code to it } }.toMap()

        override fun write(profiles: Collection<StockProfile>, at: Long) {
            writes++
            profiles.forEach { rows[it.symbol] = StoredProfile(it, at) }
        }

        override fun stats(): ProfileStats = ProfileStats(
            covered = rows.size,
            fetchedAt = rows.values.maxOfOrNull { it.updatedAt } ?: 0L,
        )

        override fun clear() = rows.clear()
    }

    private class FakeFetcher(
        private val result: Outcome<List<StockProfile>>,
    ) : ProfileFetcher {
        val asked = mutableListOf<List<String>>()
        var calls = 0

        override suspend fun fetch(
            codes: List<String>,
            onProgress: (done: Int, total: Int) -> Unit,
        ): Outcome<List<StockProfile>> {
            calls++
            asked += codes
            return result
        }
    }

    private fun profile(code: String, name: String = "票$code", price: Double = 10.0) =
        StockProfile(
            symbol = code,
            name = name,
            price = price,
            marketCap = 1_000_000_000.0,
            floatMarketCap = 800_000_000.0,
            industry = "银行Ⅱ",
            prevClose = 9.9,
            open = 10.0,
            high = 10.2,
            low = 9.8,
            changePct = 1.0,
            volumeLots = 12_000L,
            amount = 120_000_000.0,
            turnoverRate = 0.5,
            amplitude = 4.0,
            pe = 8.5,
            pb = 0.9,
            volumeRatio = 1.2,
        )

    private fun stored(code: String) = StoredProfile(profile(code), 900L)

    @Test
    fun `库里都有时一次网络都不发`() = runTest {
        val store = FakeStore(mapOf("600519.SH" to stored("600519.SH")))
        val fetcher = FakeFetcher(Outcome.Success(emptyList()))
        val source = DbProfileSource(fetcher, store) { 1_000L }

        val result = source.snapshot(listOf("600519.SH")) as Outcome.Success

        assertEquals(0, fetcher.calls)
        assertEquals(1, result.data.fromCache)
        assertEquals(0, result.data.fetched)
        assertEquals(900L, result.data.fetchedAt)
    }

    @Test
    fun `只把库里缺失的代码送去抓`() = runTest {
        val store = FakeStore(mapOf("600519.SH" to stored("600519.SH")))
        val fetched = listOf(profile("000001.SZ"))
        val fetcher = FakeFetcher(Outcome.Success(fetched))
        val source = DbProfileSource(fetcher, store) { 1_000L }

        val result = source.snapshot(listOf("600519.SH", "000001.SZ")) as Outcome.Success

        assertEquals(listOf(listOf("000001.SZ")), fetcher.asked)
        assertEquals(1, result.data.fetched)
        assertEquals(1, result.data.fromCache)
        assertEquals(1_000L, store.rows.getValue("000001.SZ").updatedAt)
        assertEquals(1, store.writes)
    }

    @Test
    fun `force 时忽略库全部重抓`() = runTest {
        val store = FakeStore(mapOf("600519.SH" to stored("600519.SH")))
        val fetcher = FakeFetcher(Outcome.Success(listOf(profile("600519.SH", price = 1481.06))))
        val source = DbProfileSource(fetcher, store) { 2_000L }

        val result = source.snapshot(listOf("600519.SH"), force = true) as Outcome.Success

        assertEquals(1, fetcher.calls)
        assertEquals(2_000L, result.data.fetchedAt)
        assertEquals(1481.06, store.rows.getValue("600519.SH").profile.price)
    }

    @Test
    fun `抓取失败但库里有旧值时返回库数据`() = runTest {
        val store = FakeStore(mapOf("600519.SH" to stored("600519.SH")))
        val fetcher = FakeFetcher(Outcome.Failure(AppError.Network("io: reset")))
        val source = DbProfileSource(fetcher, store) { 1_000L }

        val result = source.snapshot(listOf("600519.SH"), force = true)

        assertTrue(result is Outcome.Success)
        assertEquals(1, (result as Outcome.Success).data.profiles.size)
        assertEquals(0, result.data.fetched)
    }

    @Test
    fun `库空且网络失败时报错`() = runTest {
        val store = FakeStore()
        val fetcher = FakeFetcher(Outcome.Failure(AppError.Network("io: reset")))
        val source = DbProfileSource(fetcher, store) { 1_000L }

        val result = source.snapshot(listOf("600519.SH"))

        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `新鲜窗口内不联网 超出窗口才补抓`() = runTest {
        val store = FakeStore(mapOf("600519.SH" to StoredProfile(profile("600519.SH"), 900L)))

        val freshFetcher = FakeFetcher(Outcome.Success(emptyList()))
        val fresh = DbProfileSource(freshFetcher, store) { 1_000L }
            .snapshot(listOf("600519.SH"), freshWithinMs = 200L) as Outcome.Success

        assertEquals(0, freshFetcher.calls)
        assertEquals(1, fresh.data.fromCache)

        val staleFetcher = FakeFetcher(Outcome.Success(listOf(profile("600519.SH", price = 12.0))))
        val stale = DbProfileSource(staleFetcher, store) { 1_000L }
            .snapshot(listOf("600519.SH"), freshWithinMs = 50L) as Outcome.Success

        assertEquals(listOf(listOf("600519.SH")), staleFetcher.asked)
        assertEquals(1, stale.data.fetched)
    }

    @Test
    fun `升级前的老行没有明细字段 会被补抓一次`() = runTest {
        val legacy = StockProfile("600519.SH", "贵州茅台", 1480.0, 1.0e12, 1.0e12, "白酒Ⅱ")
        val store = FakeStore(mapOf("600519.SH" to StoredProfile(legacy, 900L)))
        val fetcher = FakeFetcher(Outcome.Success(listOf(profile("600519.SH", price = 1481.06))))
        val source = DbProfileSource(fetcher, store) { 1_000L }

        source.snapshot(listOf("600519.SH"))

        assertEquals(1, fetcher.calls)
        assertEquals(9.9, store.rows.getValue("600519.SH").profile.prevClose)
    }

    @Test
    fun `清空只清档案表`() = runTest {
        val store = FakeStore(mapOf("600519.SH" to stored("600519.SH")))
        val source = DbProfileSource(FakeFetcher(Outcome.Success(emptyList())), store) { 1L }

        source.clear()

        assertTrue(store.rows.isEmpty())
    }

    @Test
    fun `cached 只读库不联网 缺失的代码直接不出现在结果里`() = runTest {
        val store = FakeStore(mapOf("600519.SH" to stored("600519.SH")))
        val fetcher = FakeFetcher(Outcome.Success(emptyList()))
        val source = DbProfileSource(fetcher, store) { 1_000L }

        val cached = source.cached(listOf("600519.SH", "000001.SZ"))

        assertEquals(setOf("600519.SH"), cached.keys)
        assertEquals(0.5, cached.getValue("600519.SH").turnoverRate)
        assertEquals(8.5, cached.getValue("600519.SH").pe)
        assertEquals(0, fetcher.calls)
    }
}
