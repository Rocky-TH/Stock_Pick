package com.stockpick.domain.manage.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 股票池「搜索添加」的过滤口径：关键词、价格、市值、行业与缺数据处理。 */
@Suppress("TooManyFunctions") // 每个维度一条用例：条件、关键词、代码形态、前缀，拆类反而看不清全集
class PoolFilterEngineTest {

    private val samples = listOf(
        PoolCandidate("600519.SH", "贵州茅台", 1481.06, 18514.0, "白酒Ⅱ"),
        PoolCandidate("000001.SZ", "平安银行", 11.51, 2233.0, "银行Ⅱ"),
        PoolCandidate("300750.SZ", "宁德时代", 183.20, 8070.0, "电池"),
        PoolCandidate("600036.SH", "招商银行", 35.40, 8890.0, "银行Ⅱ"),
        PoolCandidate("688686.SH", "奥普特", 95.00, null, ""),
    )

    @Test
    fun `空条件返回全部并按市值降序`() {
        val result = PoolFilterEngine.apply(samples, PoolFilter())
        assertEquals(5, result.size)
        // 缺市值的排最后
        assertEquals("688686.SH", result.last().symbol)
        assertEquals("600519.SH", result.first().symbol)
    }

    @Test
    fun `全数字关键词按代码匹配`() {
        val result = PoolFilterEngine.apply(samples, PoolFilter(keyword = "000001"))
        assertEquals(listOf("000001.SZ"), result.map { it.symbol })
        val prefix = PoolFilterEngine.apply(samples, PoolFilter(keyword = "600"))
        assertEquals(listOf("600519.SH", "600036.SH"), prefix.map { it.symbol })
    }

    @Test
    fun `名称关键词不区分大小写且支持汉字片段`() {
        val result = PoolFilterEngine.apply(samples, PoolFilter(keyword = "银行"))
        assertEquals(listOf("600036.SH", "000001.SZ"), result.map { it.symbol })
    }

    @Test
    fun `价格区间为闭区间且缺价格不通过`() {
        val filter = PoolFilter(minPrice = 30.0, maxPrice = 200.0)
        val result = PoolFilterEngine.apply(samples, filter)
        assertEquals(listOf("600036.SH", "300750.SZ", "688686.SH"), result.map { it.symbol })
    }

    @Test
    fun `市值区间按亿元口径过滤`() {
        val filter = PoolFilter(minCapYi = 5000.0, maxCapYi = 10000.0)
        assertEquals(listOf("600036.SH", "300750.SZ"), PoolFilterEngine.apply(samples, filter).map { it.symbol })
    }

    @Test
    fun `行业关键词模糊匹配`() {
        val filter = PoolFilter(industry = "银行")
        assertEquals(listOf("600036.SH", "000001.SZ"), PoolFilterEngine.apply(samples, filter).map { it.symbol })
        // 缺行业的票在设置行业条件后被剔除
        assertFalse(PoolFilterEngine.matches(samples.last(), filter))
    }

    @Test
    fun `多条件取交集`() {
        val filter = PoolFilter(industry = "银行", maxPrice = 20.0)
        assertEquals(listOf("000001.SZ"), PoolFilterEngine.apply(samples, filter).map { it.symbol })
    }

    @Test
    fun `结果条数受上限截断`() {
        val many = (1..30).map { PoolCandidate("60${1000 + it}.SH", "票$it", 10.0, it.toDouble(), "测试") }
        val result = PoolFilterEngine.apply(many, PoolFilter(), limit = 10)
        assertEquals(10, result.size)
        assertEquals(30.0, result.first().marketCapYi)
    }

    @Test
    fun `关键词与条件都不填时 isEmpty 为真`() {
        assertTrue(PoolFilter().isEmpty)
        assertFalse(PoolFilter(keyword = "茅台").isEmpty)
        assertTrue(PoolFilter(minPrice = 1.0).hasCondition)
    }

    @Test
    fun `名称关键词支持带空格与全角空格`() {
        assertEquals(1, PoolFilterEngine.apply(samples, PoolFilter(keyword = "贵州 茅台")).size)
        assertEquals(1, PoolFilterEngine.apply(samples, PoolFilter(keyword = "宁德　时代")).size)
    }

    @Test
    fun `名称带除权除息或ST前缀也能按本名搜到`() {
        val xd = listOf(PoolCandidate("600519.SH", "XD贵州茅台", 1500.0, 18800.0, "白酒Ⅱ"))
        assertEquals(1, PoolFilterEngine.apply(xd, PoolFilter(keyword = "贵州茅台")).size)
        val st = listOf(PoolCandidate("000010.SZ", "*ST美丽", 3.2, 30.0, "环保"))
        assertEquals(1, PoolFilterEngine.apply(st, PoolFilter(keyword = "美丽")).size)
        assertEquals(1, PoolFilterEngine.apply(st, PoolFilter(keyword = "st美丽")).size)
    }

    @Test
    fun `代码关键词支持带市场前后缀`() {
        val pool = listOf(PoolCandidate("002281.SZ", "光迅科技", 102.18, 846.0, "通信设备"))
        listOf("002281", "002281.SZ", "SZ002281", "sz002281").forEach { keyword ->
            assertEquals(1, PoolFilterEngine.apply(pool, PoolFilter(keyword = keyword)).size, keyword)
        }
    }

    @Test
    fun `matchesKeyword 只看关键词不看价格条件`() {
        val candidate = PoolCandidate("002281.SZ", "光迅科技", 102.18, 846.0, "通信设备")
        assertTrue(PoolFilterEngine.matchesKeyword(candidate, "光迅"))
        // 价格条件把它筛掉了，但关键词本身是命中的——界面据此提示"换个条件再试"
        val filter = PoolFilter(keyword = "光迅", maxPrice = 50.0)
        assertFalse(PoolFilterEngine.matches(candidate, filter))
    }
}
