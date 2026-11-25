package com.stockpick.data.market.parsers

import com.stockpick.core.common.Outcome
import com.stockpick.data.market.adapter.eastmoney.EastmoneyParser
import com.stockpick.data.market.adapter.sina.SinaParser
import com.stockpick.data.market.adapter.tencent.TencentParser
import com.stockpick.data.market.codec.CodeCodec
import com.stockpick.data.market.codec.Market
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class QuoteParsersTest {
    private val fallback = Instant.ofEpochMilli(1_000L)
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val expected = listOf(CodeCodec.parse("600519.SH"))

    @Test
    fun `腾讯报文解析出价格量与时间戳`() {
        val fields = MutableList(40) { "0" }
        fields[1] = "贵州茅台"
        fields[2] = "600519"
        fields[3] = "1435.00"
        fields[4] = "1431.00"
        fields[5] = "1432.00"
        fields[6] = "23456"
        fields[30] = "20261121150000"
        fields[33] = "1445.00"
        fields[34] = "1430.00"
        fields[37] = "336000.0"
        val body = "v_sh600519=\"${fields.joinToString("~")}\";"

        val quotes = TencentParser.parse(body, expected, fallback).successOrFail()
        assertEquals(1, quotes.size)
        val quote = quotes.first()
        assertEquals("600519.SH", quote.code)
        assertEquals(1435.0, quote.last)
        assertEquals(1431.0, quote.prevClose)
        assertEquals(2345600L, quote.volume)
        assertEquals(3_360_000_000.0, quote.turnover)
        assertEquals(LocalDateTime.of(2026, 11, 21, 15, 0).atZone(shanghai).toInstant(), quote.timestamp)
    }

    @Test
    fun `腾讯报文缺字段时返回失败`() {
        val body = "v_sh600519=\"1~贵州茅台~600519\";"
        val result = TencentParser.parse(body, expected, fallback)
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `腾讯未请求的代码被忽略`() {
        val fields = MutableList(40) { "0" }
        fields[3] = "10.0"
        fields[4] = "9.0"
        val body = "v_sz000001=\"${fields.joinToString("~")}\";"
        val result = TencentParser.parse(body, expected, fallback)
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `新浪报文解析并保留原始单位`() {
        val fields = MutableList(33) { "0" }
        fields[0] = "贵州茅台"
        fields[1] = "1431.0"
        fields[2] = "1429.0"
        fields[3] = "1438.0"
        fields[4] = "1445.0"
        fields[5] = "1430.0"
        fields[8] = "2345600"
        fields[9] = "3360000000"
        fields[30] = "2026-11-21"
        fields[31] = "15:00:00"
        val body = "var hq_str_sh600519=\"${fields.joinToString(",")}\";"

        val quotes = SinaParser.parse(body, expected, fallback).successOrFail()
        assertEquals(1438.0, quotes.first().last)
        assertEquals(2_345_600L, quotes.first().volume)
        assertEquals(3_360_000_000.0, quotes.first().turnover)
        assertEquals(LocalDateTime.of(2026, 11, 21, 15, 0).atZone(shanghai).toInstant(), quotes.first().timestamp)
    }

    @Test
    fun `新浪空报文返回失败`() {
        val result = SinaParser.parse("var hq_str_sh600519=\"\";", expected, fallback)
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `东财报文解析并跳过占位值`() {
        val body = """
            {"rc":0,"data":{"total":2,"diff":[
              {"f2":1435.0,"f5":23456,"f6":336000000.0,"f12":"600519","f13":1,
               "f15":1445.0,"f16":1430.0,"f17":1432.0,"f18":1431.0,"f124":1763708400},
              {"f2":"-","f12":"000001","f13":0,"f18":"-"}
            ]}}
        """.trimIndent()

        val quotes = EastmoneyParser.parse(body, fallback).successOrFail()
        assertEquals(1, quotes.size)
        assertEquals("600519.SH", quotes.first().code)
        assertEquals(1435.0, quotes.first().last)
        assertEquals(2_345_600L, quotes.first().volume)
        assertEquals(Instant.ofEpochSecond(1763708400L), quotes.first().timestamp)
    }

    @Test
    fun `东财坏 JSON 返回失败`() {
        val result = EastmoneyParser.parse("not json", fallback)
        assertTrue(result is Outcome.Failure)
    }

    @Test
    fun `代码归一覆盖沪深北`() {
        assertEquals(Market.SH, CodeCodec.parse("600519.SH").market)
        assertEquals("sz000001", CodeCodec.toTencent(CodeCodec.parse("000001.SZ")))
        assertEquals("1.600519", CodeCodec.toEastmoney(CodeCodec.parse("600519.SH")))
        assertEquals(Market.BJ, CodeCodec.marketOfCode("430047"))
        assertEquals("430047.BJ", CodeCodec.canonicalOf("430047"))
        assertEquals("000001.SZ", CodeCodec.parsePlatform("0.000001").canonical)
    }

    @Test
    fun `非法代码抛出参数异常`() {
        assertThrows(IllegalArgumentException::class.java) { CodeCodec.parse("600519") }
    }
}

private fun <T> Outcome<T>.successOrFail(): T = when (this) {
    is Outcome.Success -> data
    is Outcome.Failure -> throw AssertionError("expected success but got $error")
}
