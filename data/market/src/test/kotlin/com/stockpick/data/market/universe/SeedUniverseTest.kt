package com.stockpick.data.market.universe

import com.stockpick.domain.market.spi.UniverseScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 出厂清单种子：解析、BOM 容错与口径过滤。 */
class SeedUniverseTest {

    @Test
    fun `解析代码与名称`() {
        val entries = SeedUniverse.parse("""[{"s":"600519.SH","n":"贵州茅台"},{"s":"000001.SZ","n":"平安银行"}]""")
        assertEquals(2, entries.size)
        assertEquals("600519.SH", entries[0].symbol)
        assertEquals("贵州茅台", entries[0].name)
    }

    @Test
    fun `带 BOM 的文本也能解析`() {
        val entries = SeedUniverse.parse("\uFEFF[{\"s\":\"600519.SH\",\"n\":\"贵州茅台\"}]")
        assertEquals(1, entries.size)
    }

    @Test
    fun `非法代码被丢弃`() {
        val text = """[{"s":"60051.SH"},{"s":"830799.BJ"},{"s":"abcdef.SH"},{"s":"000001.SZ","n":"平安银行"}]"""
        val entries = SeedUniverse.parse(text)
        assertEquals(1, entries.size)
        assertEquals("000001.SZ", entries[0].symbol)
    }

    @Test
    fun `坏报文返回空清单`() {
        assertTrue(SeedUniverse.parse("<html>").isEmpty())
        assertTrue(SeedUniverse.parse("""{"s":"600519.SH"}""").isEmpty())
    }

    @Test
    fun `深市口径只留 SZ`() {
        val entries = SeedUniverse.parse("""[{"s":"600519.SH","n":"贵州茅台"},{"s":"000001.SZ","n":"平安银行"}]""")
        val szse = SeedUniverse.scopeOf(entries, UniverseScope.SZSE)
        assertEquals(listOf("000001.SZ"), szse.map { it.symbol })
        assertEquals(2, SeedUniverse.scopeOf(entries, UniverseScope.ALL_A).size)
    }
}
