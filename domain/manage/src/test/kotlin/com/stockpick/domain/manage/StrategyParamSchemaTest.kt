package com.stockpick.domain.manage.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@Suppress("TooManyFunctions") // 一个字段清单的边界不少：清单、别名、归一、空值、标签，逐条列比塞进少数几个长用例清楚
class StrategyParamSchemaTest {
    private fun keys(category: StrategyCategory): List<String> =
        StrategyParamSchema.fields(category).map { it.key }

    @Test
    fun `条件筛选开放换手率与估值上限`() {
        val keys = keys(StrategyCategory.FILTER)
        assertTrue(keys.contains("换手率下限"), "缺换手率下限：$keys")
        assertTrue(keys.contains("换手率上限"), "缺换手率上限：$keys")
        assertTrue(keys.contains("PE上限"), "缺 PE 上限：$keys")
        assertTrue(keys.contains("PB上限"), "缺 PB 上限：$keys")
    }

    @Test
    fun `选股包含连涨与振幅上限`() {
        val keys = keys(StrategyCategory.PICK)
        assertTrue(keys.contains("连涨上限"))
        assertTrue(keys.contains("振幅上限"))
    }

    @Test
    fun `别名键在输入框里显示为规范键的值`() {
        // 历史数据用 turnover / peMax / pbMax 写的条件，打开编辑时应落在对应输入框里
        val params = mapOf("成交额下限(亿)" to "1", "turnover" to "5", "peMax" to "20", "pbMax" to "3")
        val rows = StrategyParamSchema.rows(StrategyCategory.FILTER, params).toMap()
        val values = rows.entries.associate { (field, value) -> field.key to value }
        assertEquals("5", values["换手率下限"])
        assertEquals("20", values["PE上限"])
        assertEquals("3", values["PB上限"])
        assertFalse(values.containsKey("turnover"), "别名不应单独成行：$values")
    }

    @Test
    fun `别名参数保存后只留规范键`() {
        val params = mapOf("turnover" to "5", "stop" to "-6", "take" to "10")
        val sellRows = StrategyParamSchema.rows(StrategyCategory.SELL, params)
        val sell = StrategyParamSchema.collect(sellRows, sellRows.associate { (field, value) -> field.key to value })
        assertEquals("-6", sell["止损"])
        assertEquals("10", sell["止盈"])
        assertFalse(sell.containsKey("stop"))
        assertFalse(sell.containsKey("take"))
    }

    @Test
    fun `未识别的自定义键保留为额外输入框`() {
        val params = mapOf("突破天数" to "60", "我的私货" to "abc")
        val rows = StrategyParamSchema.rows(StrategyCategory.PICK, params)
        val extra = rows.filter { it.first.hint == "自定义参数" }
        assertEquals(1, extra.size)
        assertEquals("我的私货", extra.single().first.key)
        val collected = StrategyParamSchema.collect(rows, rows.associate { (field, value) -> field.key to value })
        assertEquals("abc", collected["我的私货"])
        assertEquals("60", collected["突破天数"])
    }

    @Test
    fun `留空的输入框不落库`() {
        val rows = StrategyParamSchema.rows(StrategyCategory.PICK, emptyMap())
        val collected = StrategyParamSchema.collect(rows, rows.associate { (field, _) -> field.key to "" })
        assertTrue(collected.isEmpty(), "空值不该落库：$collected")
    }

    @Test
    fun `新建买入策略带入出厂口径`() {
        val defaults = StrategyParamSchema.defaults(StrategyCategory.BUY)
        assertEquals("-1%", defaults["低开幅度"])
        assertEquals("次日开盘", defaults["方式"])
    }

    @Test
    fun `打分字段全部可配置`() {
        val keys = keys(StrategyCategory.SCORE)
        assertEquals(listOf("趋势", "动量", "量能", "位置", "突破", "量能爆发"), keys)
    }

    @Test
    fun `键里已有单位时标签不重复拼单位`() {
        val rows = StrategyParamSchema.rows(StrategyCategory.FILTER, emptyMap())
        val labels = rows.map { it.first.label }
        assertEquals("成交额下限(亿)", labels.first())
        assertTrue(labels.none { it.contains("(亿)(亿)") }, "标签重复单位：$labels")
        assertTrue(labels.contains("换手率下限(%)"), "普通键应带单位：$labels")
    }

    @Test
    fun `卡片摘要把别名换回规范键`() {
        val named = StrategyParamSchema.canonicalNames(
            StrategyCategory.FILTER,
            mapOf("成交额下限(亿)" to "1", "turnover" to "5", "peMax" to "20", "我的私货" to "x"),
        )
        assertEquals("5", named["换手率下限"])
        assertEquals("20", named["PE上限"])
        assertEquals("x", named["我的私货"], "未知键要原样保留")
        assertFalse(named.containsKey("turnover"))
    }
}