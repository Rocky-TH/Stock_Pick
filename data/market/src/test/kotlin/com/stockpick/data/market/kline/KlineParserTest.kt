package com.stockpick.data.market.kline

import com.stockpick.core.common.Outcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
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

private const val TENCENT_STAR_SAMPLE = """
{"code":0,"data":{"sh688820":{"qfqday":[
["2026-11-25","148.000","150.200","151.000","147.000","44820264.000"]
],"qt":{"sh688820":["1","盛合晶微","688820"]}}}}
"""

private const val SINA_SAMPLE = """
[{"day":"2026-11-24","open":"1425.000","high":"1463.260","low":"1420.000","close":"1460.000","volume":"4292400"},
{"day":"2026-11-25","open":"1458.000","high":"1480.000","low":"1447.000","close":"1474.840","volume":"4667400"}]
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
        assertEquals(6842335769.0, last.amount)
    }

    @Test
    fun `解析腾讯日线与名称`() {
        val result = KlineParser.parse("600519.SH", TENCENT_SAMPLE) { TencentKlineSource.parseTencent(it, "sh600519") }
        assertTrue(result is Outcome.Success)
        val series = (result as Outcome.Success).data
        assertEquals("贵州茅台", series.name)
        assertEquals(2, series.bars.size)
        assertEquals(1460.0, series.bars.first().close)
        // 腾讯只有量（手），成交额按 收盘 × 量 × 100 股 估算：1474.84 × 46674 × 100
        assertEquals(1474.84 * 46674.000 * 100, series.bars.last().amount, 1.0)
    }

    @Test
    fun `科创板腾讯成交量按股折算成手`() {
        val result = KlineParser.parse("688820.SH", TENCENT_STAR_SAMPLE) {
            TencentKlineSource.parseTencent(it, "sh688820")
        }
        assertTrue(result is Outcome.Success)
        val last = (result as Outcome.Success).data.bars.last()
        // 腾讯对 688 段按「股」报量，44820264 股 = 448202 手
        assertEquals(448202L, last.volume)
        // 成交额按 收盘 × 手 × 100 估：150.20 × 448202 × 100 ≈ 67.3 亿
        assertEquals(150.20 * 448202.0 * 100, last.amount, 1.0)
    }

    @Test
    fun `解析新浪日线 成交量按股折算成手`() {
        val result = KlineParser.parse("600519.SH", SINA_SAMPLE, SinaKlineSource::parseSina)
        assertTrue(result is Outcome.Success)
        val series = (result as Outcome.Success).data
        assertEquals(2, series.bars.size)
        val last = series.bars.last()
        assertEquals(LocalDate.of(2026, 11, 25), last.date)
        assertEquals(1474.84, last.close)
        assertEquals(1480.0, last.high)
        // 新浪按「股」报量：4667400 股 = 46674 手
        assertEquals(46674L, last.volume)
        // 没有成交额，按 收盘 × 手 × 100 估：1474.84 × 46674 × 100
        assertEquals(1474.84 * 46674.0 * 100, last.amount, 1.0)
    }

    @Test
    fun `新浪坏报文返回失败`() {
        assertTrue(KlineParser.parse("600519.SH", "<html/>", SinaKlineSource::parseSina) is Outcome.Failure)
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
