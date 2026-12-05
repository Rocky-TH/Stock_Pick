@file:Suppress("TooManyFunctions") // 分时读写的各种边角（TTL/关池/失败回退）各一条，拆类反而更难找

package com.stockpick.data.market.intraday

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.IntradayStore
import com.stockpick.domain.market.model.IntradayPoint
import com.stockpick.domain.market.model.IntradaySeries
import com.stockpick.domain.market.spi.IntradaySource
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** 库优先的分时读取：收盘后永久命中、盘中按 60 秒 TTL、失败退回旧数据。 */
class DbIntradaySourceTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    /** 2026-12-04（周五）18:00：已收盘，库里有当天数据就算新鲜。 */
    private val afterClose = at(2026, 12, 4, 18, 0)

    /** 同一天 10:30：盘中，要看 TTL。 */
    private val inSession = at(2026, 12, 4, 10, 30)

    @Suppress("LongParameterList") // 测试里把年月日时分摊开写，比先拼字符串更直观
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private class FakeStore(var series: IntradaySeries? = null) : IntradayStore {
        var writes = 0
        var prunedBefore: String? = null
        var deleted: List<String> = emptyList()

        override fun readSeries(symbol: String): IntradaySeries? = series?.takeIf { it.symbol == symbol }

        override fun writeSeries(series: IntradaySeries) {
            writes++
            this.series = series
        }

        override fun intradayCovered(): Int = if (series == null) 0 else 1

        override fun pruneIntraday(beforeDate: String) {
            prunedBefore = beforeDate
        }

        override fun deleteSeries(codes: Collection<String>) {
            deleted = codes.toList()
            if (series?.symbol in codes) series = null
        }

        override fun clearIntraday() {
            series = null
        }
    }

    private class FakeRemote(private val result: Outcome<IntradaySeries>) : IntradaySource {
        var calls = 0

        override suspend fun series(symbol: String, force: Boolean): Outcome<IntradaySeries> {
            calls++
            return result
        }
    }

    private fun series(
        tradeDate: String,
        fetchedAt: Long,
        price: Double = 1500.0,
    ) = IntradaySeries(
        symbol = "600519.SH",
        tradeDate = tradeDate,
        prevClose = 1485.0,
        points = listOf(IntradayPoint("09:30", price, price, 1000L, 15_000_000.0)),
        fetchedAt = fetchedAt,
    )

    @Test
    fun `收盘后库里有当天数据就不联网`() = runTest {
        val store = FakeStore(series("2026-12-04", fetchedAt = afterClose - 3_600_000))
        val remote = FakeRemote(Outcome.Success(series("2026-12-04", 0L, price = 1600.0)))
        val source = DbIntradaySource(store, remote, clock = { afterClose })

        val result = source.series("600519.SH") as Outcome.Success

        assertEquals(0, remote.calls)
        assertTrue(result.data.fromCache)
        assertEquals(1500.0, result.data.lastPrice)
    }

    @Test
    fun `盘中 TTL 内命中库 超过 TTL 才重抓`() = runTest {
        val fresh = series("2026-12-04", fetchedAt = inSession - 30_000)
        val freshStore = FakeStore(fresh)
        val freshRemote = FakeRemote(Outcome.Success(fresh))
        DbIntradaySource(freshStore, freshRemote, clock = { inSession }).series("600519.SH")
        assertEquals(0, freshRemote.calls)

        val stale = series("2026-12-04", fetchedAt = inSession - 120_000)
        val staleStore = FakeStore(stale)
        val staleRemote = FakeRemote(Outcome.Success(series("2026-12-04", 0L, price = 1520.0)))
        val result = DbIntradaySource(staleStore, staleRemote, clock = { inSession }).series("600519.SH")

        assertEquals(1, staleRemote.calls)
        assertEquals(1, staleStore.writes)
        assertEquals(1520.0, (result as Outcome.Success).data.lastPrice)
        assertEquals("2026-11-29", staleStore.prunedBefore)
    }

    @Test
    fun `库里是上一交易日的数据 盘中要重抓`() = runTest {
        val store = FakeStore(series("2026-12-03", fetchedAt = inSession - 10_000))
        val remote = FakeRemote(Outcome.Success(series("2026-12-04", 0L, price = 1510.0)))
        val result = DbIntradaySource(store, remote, clock = { inSession }).series("600519.SH")

        assertEquals(1, remote.calls)
        assertEquals("2026-12-04", (result as Outcome.Success).data.tradeDate)
    }

    @Test
    fun `抓取失败退回库里的旧序列`() = runTest {
        val store = FakeStore(series("2026-12-03", fetchedAt = inSession - 10_000))
        val remote = FakeRemote(Outcome.Failure(AppError.Network("io: reset")))
        val result = DbIntradaySource(store, remote, clock = { inSession }).series("600519.SH")

        assertTrue(result is Outcome.Success)
        assertTrue((result as Outcome.Success).data.fromCache)
        assertEquals("2026-12-03", result.data.tradeDate)
    }

    @Test
    fun `库空且网络失败时报错`() = runTest {
        val store = FakeStore()
        val remote = FakeRemote(Outcome.Failure(AppError.Network("io: reset")))

        val result = DbIntradaySource(store, remote, clock = { inSession }).series("600519.SH")

        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `force 忽略库直接重抓`() = runTest {
        val store = FakeStore(series("2026-12-04", fetchedAt = afterClose - 1000))
        val remote = FakeRemote(Outcome.Success(series("2026-12-04", 0L, price = 1550.0)))

        val result = DbIntradaySource(store, remote, clock = { afterClose }).series("600519.SH", force = true)

        assertEquals(1, remote.calls)
        assertEquals(1550.0, (result as Outcome.Success).data.lastPrice)
        assertEquals(afterClose, result.data.fetchedAt)
    }

    @Test
    fun `关掉保留本地数据的票 抓到的分时不入库`() = runTest {
        val store = FakeStore()
        val remote = FakeRemote(Outcome.Success(series("2026-12-04", 0L)))

        val result = DbIntradaySource(store, remote, clock = { afterClose }, keep = { false })
            .series("600519.SH")

        assertTrue(result is Outcome.Success)
        assertEquals(1, remote.calls)
        assertEquals(0, store.writes)
        assertEquals(null, store.prunedBefore)
    }

    @Test
    fun `关掉保留本地数据的票 也不读库里的旧分时`() = runTest {
        val store = FakeStore(series("2026-12-04", fetchedAt = afterClose - 1000))
        val remote = FakeRemote(Outcome.Success(series("2026-12-04", 0L, price = 1550.0)))

        val result = DbIntradaySource(store, remote, clock = { afterClose }, keep = { false })
            .series("600519.SH")

        assertEquals(1, remote.calls)
        assertEquals(1550.0, (result as Outcome.Success).data.lastPrice)
        assertTrue(!result.data.fromCache)
    }

    @Test
    fun `关掉保留本地数据的票 网络失败时不回退旧库`() = runTest {
        val store = FakeStore(series("2026-12-04", fetchedAt = afterClose - 1000))
        val remote = FakeRemote(Outcome.Failure(AppError.Network("io: reset")))

        val result = DbIntradaySource(store, remote, clock = { afterClose }, keep = { false })
            .series("600519.SH")

        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `purge 按代码清空库里的分时且不发请求`() = runTest {
        val store = FakeStore(series("2026-12-04", fetchedAt = afterClose - 1000))
        val remote = FakeRemote(Outcome.Success(series("2026-12-04", 0L, price = 1550.0)))
        val source = DbIntradaySource(store, remote, clock = { afterClose })

        source.purge(listOf("600519.SH", "000001.SZ"))

        assertEquals(listOf("600519.SH", "000001.SZ"), store.deleted)
        assertEquals(null, store.readSeries("600519.SH"))
        assertEquals(0, remote.calls)
    }
}