package com.stockpick.data.market.adapter.custom

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.codec.CodeCodec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class JsonAliasParserTest {
    private val expected = listOf(CodeCodec.parse("600519.SH"), CodeCodec.parse("000001.SZ"))
    private val fallback = Instant.ofEpochMilli(1_000L)

    @Test
    fun `顶层数组按 symbol 与 price 识别`() {
        val body = """
            [{"symbol":"SH600519","price":1470.5,"prevClose":1450.0,"open":1455.0},
             {"symbol":"SZ000001","price":12.2,"prevclose":12.0}]
        """.trimIndent()
        val quotes = (JsonAliasParser.parse(body, expected, fallback) as Outcome.Success).data
        assertEquals(2, quotes.size)
        assertEquals("600519.SH", quotes[0].code)
        assertEquals(1470.5, quotes[0].last)
        assertEquals(1450.0, quotes[0].prevClose)
        assertEquals(12.0, quotes[1].prevClose)
        assertEquals(fallback, quotes[1].timestamp)
    }

    @Test
    fun `东财风格 data diff 数组按 f12 f2 识别`() {
        val body = """
            {"rc":0,"data":{"total":2,"diff":[
              {"f2":6.64,"f12":"300663","f13":0,"f14":"科蓝软件"},
              {"f2":21.52,"f12":"600519","f13":1,"f14":"贵州茅台"}]}}
        """.trimIndent()
        val quotes = (JsonAliasParser.parse(body, expected, fallback) as Outcome.Success).data
        assertEquals(1, quotes.size)
        assertEquals("600519.SH", quotes.first().code)
        assertEquals(21.52, quotes.first().last)
    }

    @Test
    fun `以代码为键的映射表也能识别`() {
        val body = """{"data":{"600519.SH":{"last":1480.0},"000001.SZ":{"last":12.3}}}"""
        val quotes = (JsonAliasParser.parse(body, expected, fallback) as Outcome.Success).data
        assertEquals(2, quotes.size)
    }

    @Test
    fun `不在预期列表的代码被丢弃`() {
        val body = """{"data":[{"code":"300750.SZ","price":180.0}]}"""
        val result = JsonAliasParser.parse(body, expected, fallback)
        assertTrue(result is Outcome.Failure)
        assertTrue((result as Outcome.Failure).error is AppError.DataUnavailable)
    }

    @Test
    fun `非法报文返回失败而不是抛异常`() {
        val result = JsonAliasParser.parse("not-json", expected, fallback)
        assertTrue(result is Outcome.Failure && (result as Outcome.Failure).error is AppError.DataUnavailable)
    }

    @Test
    fun `秒级时间戳按秒解释`() {
        val body = """{"data":[{"symbol":"SH600519","price":1470.0,"timestamp":1764259200}]}"""
        val quote = (JsonAliasParser.parse(body, expected, fallback) as Outcome.Success).data.first()
        assertEquals(1764259200L, quote.timestamp.epochSecond)
    }
}
