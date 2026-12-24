package com.stockpick.domain.strategy.tail

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 参数键值解析：容错口径、往返一致性与口径摘要。 */
class TailParamsTest {
    @Test
    fun `带百分号与全角符号的值都能解析`() {
        val rules = TailParams.pick(
            mapOf(
                "涨幅下限" to "2%",
                "涨幅上限" to "５",
                "换手下限" to "4%",
                "换手上限" to "12%",
                "量比下限" to "1.0",
                "市值下限" to "30",
                "市值上限" to "300",
                "回撤上限" to "3",
            ),
        )
        assertEquals(2.0, rules.changeMinPct, 0.001)
        assertEquals(5.0, rules.changeMaxPct, 0.001)
        assertEquals(12.0, rules.turnoverMaxPct, 0.001)
    }

    @Test
    fun `均线上方占比写成百分比时自动折算成比例`() {
        val asPercent = TailParams.pick(mapOf("均线上方占比" to "50"))
        val asRatio = TailParams.pick(mapOf("均线上方占比" to "0.5"))
        assertEquals(0.5, asPercent.aboveAvgMinRatio, 0.001)
        assertEquals(0.5, asRatio.aboveAvgMinRatio, 0.001)
    }

    @Test
    fun `时间写成 1435 也能归一成 14点35`() {
        val buy = TailParams.buy(mapOf("买入开始" to "1435", "买入结束" to "14：55"))
        assertEquals("14:35", buy.windowStart)
        assertEquals("14:55", buy.windowEnd)
    }

    @Test
    fun `分批笔数被钳在 1 到 5 之间`() {
        assertEquals(5, TailParams.buy(mapOf("分批笔数" to "9")).tranches)
        assertEquals(1, TailParams.buy(mapOf("分批笔数" to "0")).tranches)
    }

    @Test
    fun `低开离场统一存成负值`() {
        assertEquals(-1.5, TailParams.sell(mapOf("低开离场" to "1.5%")).weakOpenPct, 0.001)
        assertEquals(-2.0, TailParams.sell(mapOf("低开离场" to "-2%")).weakOpenPct, 0.001)
    }

    @Test
    fun `默认参数与出厂口径一致`() {
        val rules = TailParams.rules(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(2.0, rules.pick.changeMinPct, 0.001)
        assertEquals(5.0, rules.pick.changeMaxPct, 0.001)
        assertEquals(0.5, rules.pick.aboveAvgMinRatio, 0.001)
        assertEquals("14:35", rules.buy.windowStart)
        assertEquals("09:30", rules.sell.windowStart)
        assertEquals(60.0, rules.score.passScore, 0.001)
    }

    @Test
    fun `参数文本与解析往返一致`() {
        val rules = TailParams.rules(
            mapOf("涨幅下限" to "2.5", "回撤上限" to "2.5"),
            mapOf("可买分数" to "65"),
            mapOf("分批笔数" to "2"),
            mapOf("次日止盈" to "3"),
        )
        val texts = TailParams.texts(rules)
        val again = TailParams.rules(texts, texts, texts, texts)
        assertEquals(rules.pick.changeMinPct, again.pick.changeMinPct, 0.001)
        assertEquals(rules.pick.maxPullbackFromHighPct, again.pick.maxPullbackFromHighPct, 0.001)
        assertEquals(rules.score.passScore, again.score.passScore, 0.001)
        assertEquals(rules.buy.tranches, again.buy.tranches)
        assertEquals(rules.sell.takeProfitPct, again.sell.takeProfitPct, 0.001)
    }

    @Test
    fun `口径摘要把三段关键参数都写出来`() {
        val text = TailParams.describe(TailParams.rules(emptyMap(), emptyMap(), emptyMap(), emptyMap()))
        assertTrue(text.contains("涨幅2~5%"))
        assertTrue(text.contains("近10日有涨停"))
        assertTrue(text.contains("14:35~14:55"))
        assertTrue(text.contains("止盈2.5%"))
    }
}
