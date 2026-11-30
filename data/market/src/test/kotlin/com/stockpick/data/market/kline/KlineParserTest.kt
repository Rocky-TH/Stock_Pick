package com.stockpick.data.market.kline

import com.stockpick.core.common.Outcome
import com.stockpick.domain.strategy.model.KlineSeries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.LocalDate

private const val EASTMONEY_SAMPLE = """
{"rc":0,"data":{"code":"600519","market":1,"name":"贵州茅台","klines":[
"2026-11-23,1475.35,1439.00,1478.00,1428.00,56976,8223838967.00",
"2026-11-24,1425.00,1460.00,1463.26,1420.00,42924,6214192454.00",
"2026-11-25,1458.00,1474.84,1480.00,1447.00,46674,6842335769.00"
]}}
"""

private const val TENCENT_SAMPLE = """
{"code":0,"data":{"sh600519":{"qfqday":[
["2026-11-24","1425.000","1460.000","1463.260","1420.000","42924.000"],
["2026-11-25","1458.000","1474.840","1480.000","1447.000","46674.000"]
],"qt":{"sh600519":["1","贵州茅台","600519"]}}}}
"""

class KlineParserTest {
    @Test
    fun `解析东财日线与名称`() {
        val result = KlineParser.parse("600519.SH", EASTMONEY_SAMPLE, EastmoneyKlineSource::parseEastmoney)
        assertTrue(result is Outcome.Success)
        val series = (result as Outcome.Success).data
        assertEquals("贵州茅台", series.name)
        assertEquals(3, series.bars.size)
        val last = series.bars.last()
        assertEquals(LocalDate.of(2026, 11, 25), last.date)
        assertEquals(1474.84, last.close)
        assertEquals(1480.00, last.high)
        assertEquals(46674L, last.volume)
    }

    @Test
    fun `解析腾讯日线与名称`() {
        val result = KlineParser.parse("600519.SH", TENCENT_SAMPLE) { TencentKlineSource.parseTencent(it, "sh600519") }
        assertTrue(result is Outcome.Success)
        val series = (result as Outcome.Success).data
        assertEquals("贵州茅台", series.name)
        assertEquals(2, series.bars.size)
        assertEquals(1460.0, series.bars.first().close)
    }

    @Test
    fun `坏报文返回 DataUnavailable`() {
        val result = KlineParser.parse("600519.SH", "<html>oops</html>", EastmoneyKlineSource::parseEastmoney)
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `空数组返回失败而不是空序列`() {
        val body = """{"data":{"name":"x","klines":[]}}"""
        val result = KlineParser.parse("600519.SH", body, EastmoneyKlineSource::parseEastmoney)
        assertTrue(result is Outcome.Failure)
    }
}

class KlineCacheTest {
    @TempDir
    lateinit var dir: File

    private fun series(): KlineSeries = KlineSeries(
        code = "600519.SH",
        name = "贵州茅台",
        bars = listOf(
            com.stockpick.domain.strategy.model.DailyBar(LocalDate.of(2026, 11, 24), 1.0, 2.0, 1.0, 1.0, 10L, 10.0),
            com.stockpick.domain.strategy.model.DailyBar(LocalDate.of(2026, 11, 25), 1.0, 2.0, 1.0, 1.0, 10L, 10.0),
        ),
    )

    @Test
    fun `写入后 TTL 内命中、超时失效`() {
        val cache = KlineCache(File(dir, "kline.json"))
        cache.save(series(), fetchedAt = 1000L)
        val hit = cache.load("600519.SH", now = 2000L, ttlMs = 5000L)
        assertNotNull(hit)
        assertEquals(2, hit?.bars?.size)
        assertNull(cache.load("600519.SH", now = 9000L, ttlMs = 5000L))
        assertNotNull(cache.loadAny("600519.SH"))
    }

    @Test
    fun `坏缓存文件当作无缓存`() {
        val file = File(dir, "kline.json")
        file.writeText("not json")
        val cache = KlineCache(file)
        assertNull(cache.load("600519.SH", now = 1L, ttlMs = 5000L))
    }

    @Test
    fun `攒批写入只在 flush 后落盘`() {
        val file = File(dir, "kline.json")
        val cache = KlineCache(file)
        cache.save(series(), fetchedAt = 1000L)
        assertTrue(!file.exists())
        cache.flush()
        assertTrue(file.exists())
        val reopened = KlineCache(file)
        assertNotNull(reopened.load("600519.SH", now = 2000L, ttlMs = 5000L))
    }

    @Test
    fun `超过容量时淘汰最旧条目`() {
        val cache = KlineCache(File(dir, "kline.json"), capacity = 1)
        cache.save(series(), fetchedAt = 1000L)
        cache.save(series().copy(code = "000001.SZ"), fetchedAt = 2000L)
        assertNull(cache.load("600519.SH", now = 3000L, ttlMs = 5000L))
        assertNotNull(cache.load("000001.SZ", now = 3000L, ttlMs = 5000L))
    }

    @Test
    fun `手写数字解析与标准解析一致`() {
        val cases = listOf("1465.5", "-13.79", "0", "200000", "+8.07", ".5", "1465.", "", "abc", "12,3")
        cases.forEach { raw ->
            assertEquals(raw.toDoubleOrNull(), parseDoubleOrNull(raw), "double:$raw")
        }
        val longs = listOf("123456789", "-42", "0", "007", "", "12.5", "abc")
        longs.forEach { raw ->
            assertEquals(raw.toLongOrNull(), parseLongOrNull(raw), "long:$raw")
        }
    }
}
