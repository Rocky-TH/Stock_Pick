package com.stockpick.data.market.intraday

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** 分时报文解析：字段顺序、时间截断、坏数据处理。 */
class IntradayParserTest {

    private val body = """
        {"rc":0,"data":{"preClose":1485.0,"trends":[
        "2026-12-04 09:30,1489.88,1490.50,1491.00,1489.00,726,108165288.00,1489.880",
        "2026-12-04 09:31,1490.50,1491.20,1491.50,1490.40,500,74500000.00,1490.300"]}}
    """.trimIndent()

    @Test
    fun `解析出时间 收盘价 均价 量与额`() {
        val series = IntradayParser.parse(body, "600519.SH")

        assertEquals("2026-12-04", series?.tradeDate)
        assertEquals(1485.0, series?.prevClose)
        assertEquals(2, series?.points?.size)
        val first = series?.points?.first()
        assertEquals("09:30", first?.minute)
        assertEquals(1490.50, first?.price)
        assertEquals(1489.88, first?.avgPrice)
        assertEquals(726L, first?.volumeLots)
        assertEquals(108165288.0, first?.amount)
        assertEquals(1491.20, series?.lastPrice)
    }

    @Test
    fun `涨跌幅按昨收算`() {
        val series = IntradayParser.parse(body, "600519.SH")

        assertEquals((1491.20 / 1485.0 - 1.0) * 100, series?.changePct ?: 0.0, 1e-9)
        assertEquals(1226L, series?.totalVolumeLots)
        assertEquals(182665288.0, series?.totalAmount ?: 0.0, 1e-6)
    }

    @Test
    fun `空 trends 返回 null`() {
        assertNull(IntradayParser.parse("""{"data":{"preClose":1.0,"trends":[]}}""", "600519.SH"))
    }

    @Test
    fun `非 JSON 返回 null`() {
        assertNull(IntradayParser.parse("<html>busy</html>", "600519.SH"))
    }

    @Test
    fun `字段不足的行被丢弃且不影响其它点`() {
        val mixed = """{"data":{"preClose":10.0,"trends":[
            "2026-12-04 09:30,10.0,10.1,10.2,9.9",
            "2026-12-04 09:31,10.1,10.2,10.3,10.0,100,1000000.0,10.15"]}}"""

        val series = IntradayParser.parse(mixed, "000001.SZ")

        assertEquals(1, series?.points?.size)
        assertEquals("09:31", series?.points?.first()?.minute)
    }

    @Test
    fun `交易时段判断按上海时区`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val open = ZonedDateTime.of(2026, 12, 4, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val closed = ZonedDateTime.of(2026, 12, 4, 18, 0, 0, 0, zone).toInstant().toEpochMilli()
        val weekend = ZonedDateTime.of(2026, 12, 5, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertTrue(TradingCalendar.isOpen(open))
        assertTrue(!TradingCalendar.isOpen(closed))
        assertTrue(!TradingCalendar.isOpen(weekend))
        assertEquals("2026-12-04", TradingCalendar.dateText(closed))
    }

    @Test
    fun `开盘前把最近交易日回退到上一工作日`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val mondayEarly = ZonedDateTime.of(2026, 12, 7, 8, 30, 0, 0, zone).toInstant().toEpochMilli()
        val mondayNoon = ZonedDateTime.of(2026, 12, 7, 11, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals("2026-12-04", TradingCalendar.dateText(mondayEarly))
        assertEquals("2026-12-07", TradingCalendar.dateText(mondayNoon))
    }
}