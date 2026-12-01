package com.stockpick.data.market.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 东财 `ulist.np/get` 档案报文解析：字段映射、缺值跳过、市场前缀。 */
class ProfileParserTest {

    private val body = """
        {"rc":0,"data":{"total":3,"diff":[
          {"f2":1481.06,"f12":"600519","f13":1,"f14":"贵州茅台","f20":1851445855977,"f21":1851445855977,"f100":"白酒Ⅱ"},
          {"f2":11.51,"f12":"000001","f13":0,"f14":"平安银行","f20":223301278021,"f21":223301278021,"f100":"银行Ⅱ"},
          {"f2":"-","f12":"300750","f13":0,"f14":"宁德时代","f20":807000000000,"f21":700000000000,"f100":"电池"}
        ]}}
    """.trimIndent()

    @Test
    fun `解析价格市值与行业并区分沪深`() {
        val profiles = ProfileParser.parse(body)!!
        assertEquals(2, profiles.size)
        assertEquals("600519.SH", profiles[0].symbol)
        assertEquals("贵州茅台", profiles[0].name)
        assertEquals(1481.06, profiles[0].price)
        assertEquals("白酒Ⅱ", profiles[0].industry)
        assertEquals(18514.45, profiles[0].marketCapYi, 0.01)
        assertEquals("000001.SZ", profiles[1].symbol)
        assertEquals("银行Ⅱ", profiles[1].industry)
    }

    @Test
    fun `缺价格的行被跳过`() {
        // 样例里 300750 的 f2 是 "-"，解析后不在结果里
        assertEquals(2, ProfileParser.parse(body)!!.size)
    }

    @Test
    fun `坏报文返回 null`() {
        assertNull(ProfileParser.parse("<html>501</html>"))
        assertNull(ProfileParser.parse("{\"data\":{}}"))
    }
}
