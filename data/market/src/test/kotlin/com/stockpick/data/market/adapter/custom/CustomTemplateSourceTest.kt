package com.stockpick.data.market.adapter.custom

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.core.model.SourceProtocol
import com.stockpick.domain.market.model.Capability
import com.stockpick.domain.market.spi.QuoteTransport
import com.stockpick.domain.market.spi.RawResponse
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class CustomTemplateSourceTest {
    private class FakeTransport(
        var body: String = BODY,
        var fail: Boolean = false,
    ) : QuoteTransport {
        var lastUrl: String? = null

        override suspend fun get(url: String, headers: Map<String, String>): Outcome<RawResponse> {
            lastUrl = url
            if (fail) return Outcome.Failure(AppError.Network("timeout"))
            return Outcome.Success(RawResponse(body, 200, 12))
        }
    }

    private fun source(
        transport: QuoteTransport,
        template: String = "https://example.com/q={code}",
        protocol: SourceProtocol = SourceProtocol.TENCENT_TEXT,
    ) = CustomTemplateSource(
        transport = transport,
        descriptor = CustomTemplateSource.descriptorOf("custom-proxy1", "自建代理", 48.0),
        urlTemplate = template,
        protocol = protocol,
        now = { Instant.ofEpochMilli(1_000L) },
    )

    @Test
    fun `占位符按腾讯风格代码列表替换`() = runTest {
        val transport = FakeTransport()
        val result = source(transport).snapshot(listOf("600519.SH", "000001.SZ"))
        assertEquals("https://example.com/q=sh600519,sz000001", transport.lastUrl)
        val quotes = (result as Outcome.Success).data
        assertEquals(2, quotes.size)
        assertEquals(1470.0, quotes.first().last)
        assertEquals("600519.SH", quotes.first().code)
    }

    @Test
    fun `描述符沿用用户填写的先验分与名称`() {
        val descriptor = source(FakeTransport()).descriptor
        assertEquals("custom-proxy1", descriptor.id)
        assertEquals("自建代理", descriptor.displayName)
        assertEquals(48.0, descriptor.priorScore)
        assertTrue(descriptor.capabilities.contains(Capability.SNAPSHOT))
    }

    @Test
    fun `网络失败原样上抛`() = runTest {
        val result = source(FakeTransport(fail = true)).snapshot(listOf("600519.SH"))
        assertTrue(result is Outcome.Failure && (result as Outcome.Failure).error is AppError.Network)
    }

    @Test
    fun `JSON 协议按字段别名解析`() = runTest {
        val transport = FakeTransport(body = JSON_BODY)
        val result = source(transport, protocol = SourceProtocol.JSON_ALIAS).snapshot(listOf("600519.SH"))
        val quotes = (result as Outcome.Success).data
        assertEquals(1, quotes.size)
        assertEquals(1480.0, quotes.first().last)
    }

    @Test
    fun `secid 占位符按东财风格替换`() = runTest {
        val transport = FakeTransport(body = JSON_BODY)
        srcWithSecid(transport).snapshot(listOf("600519.SH", "000001.SZ"))
        assertEquals("https://example.com/q?secids=1.600519,0.000001", transport.lastUrl)
    }

    private fun srcWithSecid(transport: QuoteTransport) = source(
        transport = transport,
        template = "https://example.com/q?secids={secid}",
        protocol = SourceProtocol.JSON_ALIAS,
    )

    @Test
    fun `模板缺少占位符直接拒绝`() = runTest {
        val transport = FakeTransport()
        val result = source(transport, template = "https://example.com/q=sh600519")
            .snapshot(listOf("600519.SH"))
        assertTrue(result is Outcome.Failure && (result as Outcome.Failure).error is AppError.InvalidConfig)
        assertEquals(null, transport.lastUrl)
    }

    private companion object {
        fun tencentEntry(platform: String, code: String, last: String): String {
            val fields = MutableList(40) { "0" }
            fields[1] = code
            fields[2] = code
            fields[3] = last
            fields[4] = last
            fields[5] = last
            fields[6] = "1000"
            fields[30] = "20261127150000"
            fields[33] = last
            fields[34] = last
            return "v_$platform=\"${fields.joinToString("~")}\";"
        }

        val BODY: String = tencentEntry("sh600519", "600519", "1470.00") +
            tencentEntry("sz000001", "000001", "12.20")

        const val JSON_BODY = """{"data":[{"symbol":"SH600519","last":1480.0}]}"""
    }
}

