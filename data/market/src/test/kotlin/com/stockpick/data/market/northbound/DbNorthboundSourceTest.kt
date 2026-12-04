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

/** 库优先的北向持股：有记录（含「查过但没有」的空标记）就不再联网。 */
class DbNorthboundSourceTest {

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

    private fun holding(code: String, ratio: Double = 4.42, reportDate: String = "2026-09-30") =
        NorthboundHolding(code, reportDate, 55_263_682L, ratio, 69_555_975_438.84, 0L)

    @Test
    fun `库里有时一个请求都不发`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH")))
        val remote = FakeRemote(Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0)))
        val source = DbNorthboundSource(store, remote) { 1_000L }

        val result = source.holdings(listOf("600519.SH")) as Outcome.Success

        assertEquals(0, remote.calls)
        assertEquals(1, result.data.fromCache)
        assertEquals(4.42, result.data.holdings.single().ratio)
    }

    @Test
    fun `只把没查过的代码送去抓`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH")))
        val remote = FakeRemote(
            Outcome.Success(NorthboundSnapshot(listOf(holding("000001.SZ", ratio = 2.1)), 0, 1)),
        )
        val source = DbNorthboundSource(store, remote) { 2_000L }

        val result = source.holdings(listOf("600519.SH", "000001.SZ")) as Outcome.Success

        assertEquals(listOf("000001.SZ"), remote.asked)
        assertEquals(1, result.data.fetched)
        assertEquals(2, result.data.holdings.size)
        assertEquals(2_000L, store.rowOf("000001.SZ")?.fetchedAt)
    }

    @Test
    fun `查过但没有持股的空标记不会再问`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH", reportDate = "")))
        val remote = FakeRemote(Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0)))
        val source = DbNorthboundSource(store, remote) { 1_000L }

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
        val source = DbNorthboundSource(store, remote) { 5_000L }

        val result = source.holdings(listOf("600519.SH"), force = true) as Outcome.Success

        assertEquals(1, remote.calls)
        assertEquals(4.9, result.data.holdings.single().ratio)
        assertEquals(5_000L, store.rowOf("600519.SH")?.fetchedAt)
    }

    @Test
    fun `有旧数据时网络失败仍返回库里的`() = runTest {
        val store = FakeStore(mutableMapOf("600519.SH" to holding("600519.SH")))
        val remote = FakeRemote(Outcome.Failure(AppError.Network("io: reset")))
        val source = DbNorthboundSource(store, remote) { 1_000L }

        val result = source.holdings(listOf("600519.SH"), force = true) as Outcome.Success

        assertEquals(1, result.data.holdings.size)
    }

    @Test
    fun `库空且网络失败时报错`() = runTest {
        val store = FakeStore()
        val remote = FakeRemote(Outcome.Failure(AppError.Network("io: reset")))

        val result = DbNorthboundSource(store, remote) { 1_000L }.holdings(listOf("600519.SH"))

        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `空清单不发请求`() = runTest {
        val store = FakeStore()
        val remote = FakeRemote(Outcome.Success(NorthboundSnapshot(emptyList(), 0, 0)))

        val result = DbNorthboundSource(store, remote) { 1_000L }.holdings(emptyList())

        assertEquals(0, remote.calls)
        assertTrue(result is Outcome.Success)
    }
}