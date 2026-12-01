package com.stockpick.data.market.kline

import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.LocalDate

/** 30 根可控日线：收盘价从 [base] 起每天 +0.1 元。 */
private fun series(code: String, base: Double, count: Int = 30): KlineSeries {
    val start = LocalDate.of(2026, 11, 1)
    val bars = (0 until count).map { index ->
        val close = base + index * 0.1
        DailyBar(
            date = start.plusDays(index.toLong()),
            open = close,
            high = close + 0.2,
            low = close - 0.2,
            close = close,
            volume = 10_000L,
            amount = close * 10_000 * 100,
        )
    }
    return KlineSeries(code = code, name = "测试$code", bars = bars)
}

class BarsCacheTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `落盘后换一个实例仍能读到`() {
        val cache = KlineCache(dir)
        val saved = series("600519.SH", 10.0)
        cache.save(saved, NOW)
        cache.flush()

        val reopened = KlineCache(dir)
        val loaded = reopened.loadAny("600519.SH")
        assertNotNull(loaded)
        assertEquals(saved.bars.size, loaded?.bars?.size)
        assertEquals(saved.bars.last().close, loaded?.bars?.last()?.close)
        assertEquals("测试600519.SH", loaded?.name)
    }

    @Test
    fun `超过 TTL 视为未命中但 loadAny 仍可兜底`() {
        val cache = KlineCache(dir)
        cache.save(series("000001.SZ", 8.0), NOW)

        assertNull(cache.load("000001.SZ", NOW + TTL * 2, TTL))
        assertEquals(1, cache.stats().misses)
        assertNotNull(cache.loadAny("000001.SZ"))
    }

    @Test
    fun `统计给出覆盖只数与最新交易日`() {
        val cache = KlineCache(dir, memoryCapacity = 4)
        cache.save(series("600519.SH", 10.0), NOW)
        cache.save(series("000001.SZ", 8.0, count = 40), NOW)
        cache.flush()

        val stats = cache.stats()
        assertEquals(2, stats.entries)
        assertEquals(series("000001.SZ", 8.0, count = 40).bars.last().date.toString(), stats.lastDate)
        assertTrue(stats.bytes > 0)
        assertTrue(File(dir, "index.json").isFile)
    }

    @Test
    fun `内存只留最近几只但磁盘全留`() {
        val cache = KlineCache(dir, memoryCapacity = 2)
        val codes = listOf("600519.SH", "000001.SZ", "300750.SZ", "601318.SH", "688111.SH")
        codes.forEach { cache.save(series(it, 10.0), NOW) }
        cache.flush()

        // 内存只留 2 只，但索引里的 5 只都应留在盘上
        assertEquals(codes.size, cache.stats().entries)
        val fromDisk = KlineCache(dir).loadAny("600519.SH")
        assertNotNull(fromDisk)
    }

    @Test
    fun `清空后统计归零且读不到`() {
        val cache = KlineCache(dir)
        cache.save(series("600519.SH", 10.0), NOW)
        cache.flush()
        cache.clear()

        assertEquals(0, cache.stats().entries)
        assertNull(cache.loadAny("600519.SH"))
    }

    private companion object {
        const val NOW = 1_796_000_000_000L
        const val TTL = 6 * 60 * 60 * 1000L
    }
}
