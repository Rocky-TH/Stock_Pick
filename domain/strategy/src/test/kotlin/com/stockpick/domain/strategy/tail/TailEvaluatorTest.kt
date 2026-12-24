package com.stockpick.domain.strategy.tail

import com.stockpick.domain.strategy.model.DailyBar
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** 尾盘判定：过滤、打分、买卖计划三段的关键口径。 */
@Suppress("TooManyFunctions", "LongParameterList") // 测试类：一例一函数 + 构造快照的默认参数表，拆开反而看不清
class TailEvaluatorTest {
    private val rules = TailRules()

    private fun facts(
        last: Double = 20.0,
        prevClose: Double = 19.4,
        turnover: Double = 6.0,
        volRatio: Double = 2.0,
        capYi: Double = 80.0,
        amountYi: Double = 3.0,
        high: Double = 20.2,
        aboveAvg: Double? = 0.8,
    ) = TailFacts(
        last = last,
        prevClose = prevClose,
        turnoverRate = turnover,
        volRatio = volRatio,
        floatCapYi = capYi,
        amountYi = amountYi,
        high = high,
        low = 19.0,
        aboveAvgRatio = aboveAvg,
    )

    /** 8 根日线：前 2 根平时，倒数第 4 根 +9.9% 涨停（主板 10%），其余小幅波动。 */
    private fun barsWithLimitUp(): List<DailyBar> = listOf(
        bar(10.0), bar(10.1), bar(10.0), bar(10.2),
        bar(11.2), bar(11.3), bar(11.5), bar(12.0),
    )

    private fun bar(close: Double): DailyBar = DailyBar(
        date = LocalDate.of(2026, 12, 1),
        open = close,
        high = close,
        low = close,
        close = close,
        volume = 100_000,
        amount = close * 100_000,
    )

    private fun evaluate(facts: TailFacts, bars: List<DailyBar> = barsWithLimitUp()): TailDecision =
        TailEvaluator.evaluate("600000.SH", "浦发银行", facts, bars, rules, SCANNED_AT)

    @Test
    fun `全部条件达标时判为可买并给出三笔买入计划`() {
        val decision = evaluate(facts())
        assertEquals(TailVerdict.BUY, decision.verdict)
        assertTrue(decision.passed)
        assertNull(decision.rejectReason)
        val plan = decision.plan!!
        assertEquals(3, plan.tranches.size)
        assertEquals(listOf(40.0, 30.0, 30.0), plan.tranches.map { it.weightPct })
        assertEquals("14:35", plan.tranches.first().time)
        assertTrue(plan.tranches.last().time <= "14:55")
        assertTrue(plan.sellLines.any { it.contains("高开") })
        assertTrue(decision.score >= rules.score.passScore)
    }

    @Test
    fun `涨幅超过上限直接淘汰且不给计划`() {
        val decision = evaluate(facts(last = 21.0, prevClose = 19.4))
        assertEquals(TailVerdict.DROP, decision.verdict)
        assertNull(decision.plan)
        assertTrue(decision.rejectReason!!.contains("涨幅"))
    }

    @Test
    fun `换手率低于下限淘汰`() {
        val decision = evaluate(facts(turnover = 2.0))
        assertEquals(TailVerdict.DROP, decision.verdict)
        assertTrue(decision.rejectReason!!.contains("换手率"))
    }

    @Test
    fun `近期没有涨停时按参数淘汰`() {
        val flat = listOf(10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0).map(::bar)
        val decision = evaluate(facts(), flat)
        assertEquals(TailVerdict.DROP, decision.verdict)
        assertTrue(decision.reasons.any { it.contains("无涨停") })
    }

    @Test
    fun `分时缺失时不判罚只给一半强度分`() {
        val missing = evaluate(facts(aboveAvg = null))
        val strong = evaluate(facts(aboveAvg = 0.95))
        assertEquals(TailVerdict.BUY, missing.verdict)
        assertTrue(missing.score < strong.score)
        assertTrue(missing.reasons.any { it.contains("分时缺失") })
    }

    @Test
    fun `分时站上均价线占比不足时淘汰`() {
        val decision = evaluate(facts(aboveAvg = 0.2))
        assertEquals(TailVerdict.DROP, decision.verdict)
        assertTrue(decision.rejectReason!!.contains("均价线"))
    }

    @Test
    fun `尾盘距高点回撤过大时淘汰`() {
        val decision = evaluate(facts(last = 20.0, prevClose = 19.4, high = 21.0))
        assertEquals(TailVerdict.DROP, decision.verdict)
        assertTrue(decision.rejectReason!!.contains("回撤"))
    }

    @Test
    fun `分数不足可买线但条件全过时判为观察`() {
        val strict = TailRules(score = TailScoreRules(passScore = 99.0))
        val decision = TailEvaluator.evaluate(
            "600000.SH", "浦发银行", facts(volRatio = 1.05, capYi = 120.0), barsWithLimitUp(), strict, SCANNED_AT,
        )
        assertEquals(TailVerdict.WATCH, decision.verdict)
        assertFalse(decision.passed)
        assertNotNull(decision.plan)
        assertTrue(decision.rejectReason!!.contains("先观察"))
    }

    @Test
    fun `量比甜点区得分高于过热区`() {
        val sweet = TailEvaluator.scoreParts(facts(volRatio = 2.5), rules.score, 1)
        val hot = TailEvaluator.scoreParts(facts(volRatio = 6.0), rules.score, 1)
        val sweetVolume = sweet.first { it.label == "量能" }.score
        val hotVolume = hot.first { it.label == "量能" }.score
        assertTrue(sweetVolume > hotVolume)
    }

    @Test
    fun `涨停按板块判定——创业板九点八不算涨停`() {
        val bars = listOf(10.0, 10.0, 10.98, 11.0, 11.0, 11.0).map(::bar)
        assertEquals(0, TailEvaluator.limitUpDays("300001.SZ", bars, 5))
        assertEquals(1, TailEvaluator.limitUpDays("600001.SH", bars, 5))
        assertEquals(20.0, TailEvaluator.limitPctOf("300001.SZ"), 0.001)
        assertEquals(10.0, TailEvaluator.limitPctOf("600001.SH"), 0.001)
    }

    @Test
    fun `无当日行情时直接淘汰`() {
        val decision = TailEvaluator.evaluate(
            "600000.SH", "浦发银行", TailFacts(), barsWithLimitUp(), rules, SCANNED_AT,
        )
        assertEquals(TailVerdict.DROP, decision.verdict)
        assertTrue(decision.rejectReason!!.contains("无当日行情"))
    }

    @Test
    fun `次日高开超过阈值时提示先走一半`() {
        val next = facts(last = 21.0, prevClose = 20.0, volRatio = 2.0, aboveAvg = null)
            .copy(open = 20.8)
        val advice = TailEvaluator.exitAdvice("600000.SH", cost = 20.0, facts = next, rules = rules.sell)
        assertTrue(advice.contains("高开"))
    }

    @Test
    fun `次日平开但已达到止盈线时提示止盈离场`() {
        val next = facts(last = 20.7, prevClose = 20.0, volRatio = 2.0, aboveAvg = null)
            .copy(open = 20.05)
        val advice = TailEvaluator.exitAdvice("600000.SH", cost = 20.0, facts = next, rules = rules.sell)
        assertTrue(advice.contains("止盈"))
    }

    @Test
    fun `次日低开走弱时提示立即离场`() {
        val next = facts(last = 19.5, prevClose = 20.0, volRatio = 1.2, aboveAvg = null)
            .copy(open = 19.6)
        val advice = TailEvaluator.exitAdvice("600000.SH", cost = 20.0, facts = next, rules = rules.sell)
        assertTrue(advice.contains("低开") || advice.contains("止损"))
    }

    @Test
    fun `缩量涨停时允许继续持有`() {
        val next = facts(last = 22.0, prevClose = 20.0, volRatio = 0.6, aboveAvg = null)
            .copy(open = 21.2)
        val advice = TailEvaluator.exitAdvice("600000.SH", cost = 20.0, facts = next, rules = rules.sell)
        assertTrue(advice.contains("缩量涨停"))
    }

    @Test
    fun `成本缺失时不瞎给动作`() {
        val advice = TailEvaluator.exitAdvice("600000.SH", cost = 0.0, facts = facts(), rules = rules.sell)
        assertTrue(advice.contains("无法判定"))
    }

    private companion object {
        const val SCANNED_AT = 1_766_000_000_000L
    }
}
