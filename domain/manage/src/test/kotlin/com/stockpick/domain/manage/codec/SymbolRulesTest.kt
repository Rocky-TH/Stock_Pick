package com.stockpick.domain.manage.codec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SymbolRulesTest {
    @Test
    fun `纯数字按号段补交易所后缀`() {
        assertEquals("600519.SH", SymbolRules.normalize("600519"))
        assertEquals("000001.SZ", SymbolRules.normalize("000001"))
        assertEquals("300750.SZ", SymbolRules.normalize("300750"))
        assertEquals("830799.BJ", SymbolRules.normalize("830799"))
    }

    @Test
    fun `支持前缀与后缀两种写法`() {
        assertEquals("600519.SH", SymbolRules.normalize("sh600519"))
        assertEquals("000001.SZ", SymbolRules.normalize("SZ000001"))
        assertEquals("600519.SH", SymbolRules.normalize("600519.SH"))
        assertEquals("830799.BJ", SymbolRules.normalize(" 830799.bj "))
    }

    @Test
    fun `后缀与号段矛盾时拒绝`() {
        assertNull(SymbolRules.normalize("600519.SZ"))
        assertNull(SymbolRules.normalize("300750.SH"))
    }

    @Test
    fun `非法输入返回 null`() {
        assertNull(SymbolRules.normalize(""))
        assertNull(SymbolRules.normalize("abc"))
        assertNull(SymbolRules.normalize("60051"))
        assertNull(SymbolRules.normalize("900001.XX"))
    }

    @Test
    fun `批量解析兼容中英文分隔符并去重`() {
        val codes = SymbolRules.normalizeAll("600519, 000001，300750；600519\nsh601318")
        assertEquals(listOf("600519.SH", "000001.SZ", "300750.SZ", "601318.SH"), codes)
    }
}
