package com.stockpick.data.market.universe

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.store.UniverseRow
import com.stockpick.data.market.store.UniverseStore
import com.stockpick.domain.market.spi.UniverseEntry
import com.stockpick.domain.market.spi.UniverseScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 本地库优先的全 A 清单：库里有完整清单就不联网，库空/不完整或 force 才拉网络。 */
class PersistentUniverseTest {

    private class FakeStore(initial: List<UniverseRow> = emptyList()) : UniverseStore {
        val rows = initial.toMutableList()
        var writes = 0

        override fun readAll(): List<UniverseRow> = rows.toList()

        override fun replaceAll(entries: Collection<UniverseEntry>, at: Long) {
            writes++
            rows.clear()
            entries.forEach { rows += UniverseRow(it.symbol, it.name, at) }
        }

        override fun covered(): Int = rows.size

        override fun latestAt(): Long = rows.maxOfOrNull { it.updatedAt } ?: 0L
    }

    /** 网络层被替换成「数调用次数」的空壳，用来证明库里有时真的不发请求。 */
    private class CountingNetwork(
        private val result: Outcome<List<UniverseEntry>>,
    ) : UniverseSource {
        var calls = 0

        override suspend fun fetch(scope: UniverseScope): Outcome<List<UniverseEntry>> {
            calls++
            return result
        }
    }

    private val seeded = listOf(
        UniverseRow("600519.SH", "贵州茅台", 900L),
        UniverseRow("000001.SZ", "平安银行", 900L),
    )

    @Test
    fun `库里有完整清单时不联网`() = runTest {
        val store = FakeStore(seeded)
        val network = CountingNetwork(Outcome.Failure(AppError.Network("should not be called")))
        val universe = PersistentUniverse(store, network, { 1_000L }, minComplete = seeded.size)

        val result = universe.list(UniverseScope.ALL_A) as Outcome.Success

        assertEquals(0, network.calls)
        assertEquals(2, result.data.size)
    }

    @Test
    fun `库内清单明显不完整时自动重拉并覆盖`() = runTest {
        val store = FakeStore(seeded)
        val fetched = listOf(
            UniverseEntry("600519.SH", "贵州茅台"),
            UniverseEntry("000001.SZ", "平安银行"),
            UniverseEntry("002281.SZ", "光迅科技"),
        )
        val network = CountingNetwork(Outcome.Success(fetched))
        val universe = PersistentUniverse(store, network, { 1_000L }, minComplete = 4000)

        val result = universe.list(UniverseScope.ALL_A) as Outcome.Success

        assertEquals(1, network.calls)
        assertEquals(fetched, result.data)
        assertEquals(3, store.rows.size)
    }

    @Test
    fun `深市口径按后缀从同一张表里筛`() = runTest {
        val store = FakeStore(seeded)
        val network = CountingNetwork(Outcome.Failure(AppError.Network("x")))
        val universe = PersistentUniverse(store, network, { 1_000L }, minComplete = seeded.size)

        val result = universe.list(UniverseScope.SZSE) as Outcome.Success

        assertEquals(listOf("000001.SZ"), result.data.map { it.symbol })
    }

    @Test
    fun `库为空时联网并写回库`() = runTest {
        val store = FakeStore()
        val fetched = listOf(UniverseEntry("600519.SH", "贵州茅台"))
        val network = CountingNetwork(Outcome.Success(fetched))
        val universe = PersistentUniverse(store, network, clock = { 1_000L })

        val result = universe.list(UniverseScope.ALL_A) as Outcome.Success

        assertEquals(1, network.calls)
        assertEquals(fetched, result.data)
        assertEquals(1, store.rows.size)
        assertEquals(1_000L, store.rows.first().updatedAt)
    }

    @Test
    fun `force 时忽略库重新拉取并整表覆盖`() = runTest {
        val store = FakeStore(seeded)
        val fetched = listOf(UniverseEntry("601398.SH", "工商银行"))
        val network = CountingNetwork(Outcome.Success(fetched))
        val universe = PersistentUniverse(store, network, clock = { 5_000L })

        val result = universe.list(UniverseScope.ALL_A, force = true) as Outcome.Success

        assertEquals(1, network.calls)
        assertEquals(listOf("601398.SH"), result.data.map { it.symbol })
        assertEquals(1, store.rows.size)
    }

    @Test
    fun `库空且联网失败时报错`() = runTest {
        val store = FakeStore()
        val error = AppError.Network("io: reset")
        val universe = PersistentUniverse(store, CountingNetwork(Outcome.Failure(error)), clock = { 1L })

        val result = universe.list(UniverseScope.ALL_A)

        assertTrue(result is Outcome.Failure)
    }
}
