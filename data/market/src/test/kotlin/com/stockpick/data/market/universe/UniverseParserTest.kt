package com.stockpick.data.market.universe

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class UniverseParserTest {
    @Test
    fun `解析总数并按市场字段补后缀`() {
        val body = """
            {"rc":0,"data":{"total":3,"diff":[
              {"f12":"300663","f13":0,"f14":"科蓝软件"},
              {"f12":"600519","f13":1,"f14":"贵州茅台"},
              {"f12":"000001","f13":0,"f14":"平安银行"}]}}
        """.trimIndent()
        val page = UniverseParser.parse(body)!!
        assertEquals(3, page.total)
        assertEquals(listOf("300663.SZ", "600519.SH", "000001.SZ"), page.entries.map { it.symbol })
        assertEquals("贵州茅台", page.entries[1].name)
    }

    @Test
    fun `空 diff 保留总数`() {
        val page = UniverseParser.parse("""{"data":{"total":0,"diff":[]}}""")!!
        assertEquals(0, page.total)
        assertEquals(0, page.entries.size)
    }

    @Test
    fun `缺 data 节点返回 null`() {
        assertNull(UniverseParser.parse("""{"rc":0}"""))
        assertNull(UniverseParser.parse("broken"))
    }
}
