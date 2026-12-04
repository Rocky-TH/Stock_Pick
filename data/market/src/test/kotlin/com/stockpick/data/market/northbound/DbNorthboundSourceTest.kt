package com.stockpick.data.market.northbound

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.NorthboundStore
import com.stockpick.domain.market.model.NorthboundHolding
import com.stockpick.domain.market.model.NorthboundSnapshot
import com.stockpick.domain.market.spi.NorthboundSource
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 库优先的北向持股：当天抓过就不再联网，跨天刷新一次。
 *
 * M11 的口径是「每天获取并本地保存」，所以新鲜度按**自然日**判断，而不是按报告期。
 */
class DbNorthboundSourceTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    /** 2026-12-04（周五）10:00，当作「今天」。 */
    private val today = at(2026, 12, 4, 10, 0)

    /** 前一天同一时刻。 */
    private val yesterday = today - DAY

    @Suppress("LongParameterList") // 测试里把年月日时分摊开写，比先拼字符串更直观
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private class FakeStore(private val rows: MutableMap<String, NorthboundHolding> = mutableMapOf()) :
        NorthboundStore {
        var writes = 0

        override fun readHoldings(codes: Collection<String>): Map<String, NorthboundHolding> =
            codes.mapNotNull { code -> rows[code]?.let { code to it } }.toMap()

        override fun writeHoldings(holdings: Collection<NorthboundHolding>) {
            writes++
            holdings.forEach { rows[it.symbol] = it }
        }

        override fun holdingsCovered(): Int = rows.count { it.value.reportDate.isNotBlank() }

        override fun clearHoldings() = rows.clear()

        fun rowOf(code: String): NorthboundHolding? = rows[code]
    }

    private class FakeRemote(private val result: Outcome<NorthboundSnapshot>) : NorthboundSource {
        var calls = 0
        var asked: List<String> = emptyList()

        override suspend fun holdings(codes: List<String>, force: Boolean): Outcome<NorthboundSnapshot> {
            calls++
            asked = codes
            return result
        }
    }

    @Suppress("LongParameterList") // 夹具：四个字段各自给默认值，用例只改关心的那一项
    private fun holding(
        code: String,
        ratio: Double = 4.42,
        reportDate: String = "2026-09-30",
        fetchedAt: Long = today,
    ) = NorthboundHolding(code, reportDate, 55_263_682L, ratio, 69_555_975_438.84, fetchedAt)

    @Test
    fun `当天抓过时一个请求都不发`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH")))
        val remote = FakeRemote(Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0)))
        val source = DbNorthboundSource(store, remote) { today + 1_000L }

        val result = source.holdings(listOf("600519.SH")) as Outcome.Success

        assertEquals(0, remote.calls)
        assertEquals(1, result.data.fromCache)
        assertEquals(4.42, result.data.holdings.single().ratio)
    }

    @Test
    fun `跨天后的第一轮重新抓并覆盖本地`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH", fetchedAt = yesterday)))
        val remote = FakeRemote(
            Outcome.Success(NorthboundSnapshot(listOf(holding("600519.SH", ratio = 5.1)), 0, 1)),
        )
        val source = DbNorthboundSource(store, remote) { today }

        val result = source.holdings(listOf("600519.SH")) as Outcome.Success

        assertEquals(1, remote.calls)
        assertEquals(5.1, result.data.holdings.single().ratio)
        assertEquals(today, store.rowOf("600519.SH")?.fetchedAt)
    }

    @Test
    fun `只把没查过的代码送去抓`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH")))
        val remote = FakeRemote(
            Outcome.Success(NorthboundSnapshot(listOf(holding("000001.SZ", ratio = 2.1)), 0, 1)),
        )
        val source = DbNorthboundSource(store, remote) { today + 1_000L }

        val result = source.holdings(listOf("600519.SH", "000001.SZ")) as Outcome.Success

        assertEquals(listOf("000001.SZ"), remote.asked)
        assertEquals(1, result.data.fetched)
        assertEquals(2, result.data.holdings.size)
    }

    @Test
    fun `查过但没有持股的空标记当天不会重复问`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH", reportDate = "")))
        val remote = FakeRemote(Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0)))
        val source = DbNorthboundSource(store, remote) { today + 1_000L }

        val result = source.holdings(listOf("600519.SH")) as Outcome.Success

        assertEquals(0, remote.calls)
        assertTrue(result.data.holdings.isEmpty())
    }

    @Test
    fun `force 时忽略库全量重抓`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH", ratio = 1.0)))
        val remote = FakeRemote(
            Outcome.Success(NorthboundSnapshot(listOf(holding("600519.SH", ratio = 4.9)), 0, 1)),
        )
        val source = DbNorthboundSource(store, remote) { today + 5_000L }

        val result = source.holdings(listOf("600519.SH"), force = true) as Outcome.Success

        assertEquals(1, remote.calls)
        assertEquals(4.9, result.data.holdings.single().ratio)
        assertEquals(today + 5_000L, store.rowOf("600519.SH")?.fetchedAt)
    }

    @Test
    fun `有旧数据时网络失败仍返回库里的`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH", fetchedAt = yesterday)))
        val remote = FakeRemote(Outcome.Failure(AppError.Network("io: reset")))
        val source = DbNorthboundSource(store, remote) { today }

        val result = source.holdings(listOf("600519.SH")) as Outcome.Success

        assertEquals(1, result.data.holdings.size)
    }

    @Test
    fun `库空且网络失败时报错`() = runTest {
        val store = FakeStore()
        val remote = FakeRemote(Outcome.Failure(AppError.Network("io: reset")))

        val result = DbNorthboundSource(store, remote) { today }.holdings(listOf("600519.SH"))

        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `空清单不发请求`() = runTest {
        val store = FakeStore()
        val remote = FakeRemote(Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0)))

        val result = DbNorthboundSource(store, remote) { today }.holdings(emptyList())

        assertEquals(0, remote.calls)
        assertTrue(result is Outcome.Success)
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}