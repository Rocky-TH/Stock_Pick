package com.stockpick.data.market.parsers

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.data.market.adapter.xueqiu.XueqiuParser
import com.stockpick.data.market.adapter.xueqiu.XueqiuSource
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.RawResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class XueqiuParserTest {
    private val fallback = Instant.ofEpochMilli(1_000L)
    private val expected = listOf(CodeCodec.parse("600519.SH"), CodeCodec.parse("000001.SZ"))

    @Test
    fun `解析实时报价数组`() {
        val body = """
            {"data":[
              {"symbol":"SH600519","current":1485.75,"last_close":1460.21,"open":1450.89,
               "high":1489.09,"low":1423.9,"volume":6722940,"amount":9796311852.0,"timestamp":1795162307000},
              {"symbol":"SZ000001","current":11.62,"last_close":11.55,"open":11.57,
               "high":11.7,"low":11.5,"volume":34567890,"amount":401234567.0,"timestamp":1795162307000}
            ]}
        """.trimIndent()

        val quotes = XueqiuParser.parse(body, expected, fallback).successOrFail()
        assertEquals(2, quotes.size)
        val maotai = quotes.first { it.code == "600519.SH" }
        assertEquals(1485.75, maotai.last)
        assertEquals(1460.21, maotai.prevClose)
        assertEquals(1450.89, maotai.open)
        assertEquals(6_722_940L, maotai.volume)
        assertEquals(9_796_311_852.0, maotai.turnover)
        assertEquals(Instant.ofEpochMilli(1795162307000L), maotai.timestamp)
    }

    @Test
    fun `兼容批量 items 结构`() {
        val body = """
            {"data":{"items":[
              {"quote":{"symbol":"SH600519","current":1485.75,"last_close":1460.21,"volume":100,"amount":1000}}
            ]}}
        """.trimIndent()

        val quotes = XueqiuParser.parse(body, expected, fallback).successOrFail()
        assertEquals(1, quotes.size)
        assertEquals(1485.75, quotes.first().last)
    }

    @Test
    fun `未请求的标的被过滤`() {
        val body = """{"data":[{"symbol":"SH601318","current":50.0,"last_close":49.0}]}"""
        val result = XueqiuParser.parse(body, expected, fallback)
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `空 data 返回失败`() {
        val result = XueqiuParser.parse("""{"data":[]}""", expected, fallback)
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `无 cookie 时源未就绪且不发请求`() = runBlocking {
        val transport = FixedTransport("""{"data":[]}""")
        val source = XueqiuSource(transport) { null }

        assertFalse(source.isReady)
        val result = source.snapshot(listOf("600519.SH"))
        assertTrue(result is Outcome.Failure)
        assertEquals(AppError.Unauthorized, (result as Outcome.Failure).error)
        assertEquals(0, transport.calls)
    }

    @Test
    fun `有 cookie 时带上 Cookie 头并拼大写代码`() = runBlocking {
        val body = """{"data":[{"symbol":"SH600519","current":1485.75,"last_close":1460.21}]}"""
        val transport = FixedTransport(body)
        val source = XueqiuSource(transport) { "xq_a_token=abc" }

        assertTrue(source.isReady)
        val quotes = source.snapshot(listOf("600519.SH")).successOrFail()
        assertEquals(1, quotes.size)
        assertTrue(transport.lastUrl.orEmpty().contains("symbol=SH600519"))
        assertEquals("xq_a_token=abc", transport.lastHeaders["Cookie"])
    }
}

private class FixedTransport(private val body: String) : QuoteTransport {
    var calls: Int = 0
    var lastUrl: String? = null
    var lastHeaders: Map<String, String> = emptyMap()

    override suspend fun get(url: String, headers: Map<String, String>): Outcome<RawResponse> {
        calls++
        lastUrl = url
        lastHeaders = headers
        return Outcome.Success(RawResponse(body, 200, 10))
    }
}

private fun <T> Outcome<T>.successOrFail(): T = when (this) {
    is Outcome.Success -> data
    is Outcome.Failure -> throw AssertionError("expected success but got $error")
}
