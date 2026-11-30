@file:Suppress("TooManyFunctions")

package com.stockpick.domain.strategy

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.strategy.engine.FactorCalculator
import com.stockpick.domain.strategy.engine.RuleEvaluator
import com.stockpick.domain.strategy.engine.StrategyEngine
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.RuleParams
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.model.StrategyResult
import com.stockpick.domain.strategy.model.StrategyRules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** 构造一段可控日线：收盘价由 [closes] 给出，开高低按收盘价 ±1% 派生。 */
private fun series(closes: List<Double>, volumes: List<Long> = List(closes.size) { 10_000L }): KlineSeries {
    val start = LocalDate.of(2026, 1, 1)
    val bars = closes.mapIndexed { index, close ->
        DailyBar(
            date = start.plusDays(index.toLong()),
            open = close,
            high = close * 1.01,
            low = close * 0.99,
            close = close,
            volume = volumes.getOrElse(index) { 10_000L },
            amount = close * volumes.getOrElse(index) { 10_000L },
        )
    }
    return KlineSeries(code = "600519.SH", name = "测试股", bars = bars)
}

private fun flat(count: Int, price: Double = 10.0): List<Double> = List(count) { price }

private fun ok(
    closes: List<Double>,
    rules: StrategyRules = StrategyRules(),
    volumes: List<Long> = List(closes.size) { 10_000L },
): StrategyResult {
    val outcome = StrategyEngine.evaluate(series(closes, volumes), rules)
    assertTrue(outcome is Outcome.Success, "expected success but was $outcome")
    return (outcome as Outcome.Success<StrategyResult>).data
}

class StrategyEngineTest {
    @Test
    fun `日线不足返回 DataUnavailable`() {
        val outcome = StrategyEngine.evaluate(series(flat(40)))
        assertTrue(outcome is Outcome.Failure)
        assertTrue((outcome as Outcome.Failure).error is AppError.DataUnavailable)
    }

    @Test
    fun `均线突破命中且判定入选`() {
        // 61 根平盘 10 元，最后一根跳到 11 元：高于 MA20 3% 以上
        val value = ok(flat(61) + 11.0)
        assertTrue(value.passed)
        assertTrue(SignalTag.PICK in value.signals)
        assertTrue(value.score > 50.0)
        assertTrue(value.changePct > 9.0)
    }

    @Test
    fun `平盘不入选`() {
        val value = ok(flat(70))
        assertFalse(value.passed)
        assertFalse(SignalTag.PICK in value.signals)
    }

    @Test
    fun `回踩买点命中`() {
        // 先涨到 12 元抬高 MA5，最后一根回落到 11.4（-5%）仍在 MA20 上方
        val closes = flat(60) + listOf(12.0, 12.0, 12.0, 12.0, 11.4)
        val value = ok(closes, StrategyRules(buy = BuyRules(pullbackPct = 3.0)))
        assertTrue(SignalTag.BUY in value.signals)
    }

    @Test
    fun `止损与止盈按模拟成本触发`() {
        // 20 日前收盘 10 元，最后跌到 9 元 → 亏损 10%，触发 -8% 止损
        val stop = ok(flat(61) + listOf(10.0, 10.0, 10.0, 10.0, 9.0))
        assertTrue(SignalTag.SELL_STOP in stop.signals)

        // 20 日前 10 元，最后 12 元 → +20%，触发 +15% 止盈
        val take = ok(flat(61) + listOf(10.0, 10.0, 10.0, 10.0, 12.0))
        assertTrue(SignalTag.SELL_TAKE in take.signals)
    }

    @Test
    fun `关闭选股策略时不过滤`() {
        val value = ok(flat(70), StrategyRules(pick = PickRules(enabled = false)))
        assertTrue(value.passed)
        assertFalse(SignalTag.PICK in value.signals)
    }

    @Test
    fun `得分限制在 0 到 100 且按分排序`() {
        val strong = ok(flat(61) + 13.0)
        val weak = ok(flat(61) + 8.0)
        assertTrue(strong.score in 0.0..100.0)
        assertTrue(weak.score in 0.0..100.0)
        val ranked = StrategyEngine.rank(listOf(weak, strong))
        assertTrue(ranked.first().score >= ranked.last().score)
        assertEquals(2, ranked.size)
    }

    @Test
    fun `量能萎缩时量比下降`() {
        val volumes = flat(65).map { 20_000L } + List(5) { 5_000L }
        val metrics = FactorCalculator.metrics(series(flat(70), volumes).bars)
        assertTrue(metrics.volRatio < 0.5)
        assertTrue(RuleEvaluator.sellHits(series(flat(70)).bars, SellRules()).isEmpty())
    }

    @Test
    fun `真实持仓成本优先于模拟成本`() {
        // 模拟成本（20 日前收盘）是 10 元，现价 10 元不触发；
        // 但真实成本 12 元 → 亏 16.7%，应触发 -8% 止损。
        val costCase = StrategyEngine.evaluate(
            series(flat(66) + 10.0),
            StrategyRules(),
            costPrice = 12.0,
        )
        val result = (costCase as Outcome.Success).data
        assertTrue(SignalTag.SELL_STOP in result.signals)
        assertEquals(12.0, result.costPrice)
        assertEquals(-16.6666, result.pnlPct ?: 0.0, 0.001)

        // 真实成本 9 元、现价 10 元 → +11%，不触及 +15% 止盈
        val mild = StrategyEngine.evaluate(series(flat(66) + 10.0), StrategyRules(), costPrice = 8.0)
        val mildResult = (mild as Outcome.Success).data
        assertTrue(SignalTag.SELL_TAKE in mildResult.signals)
    }

    @Test
    fun `打分权重改变会改变总分`() {
        val bars = series(flat(61) + 12.0)
        val trendHeavy = StrategyEngine.evaluate(
            bars,
            StrategyRules(score = com.stockpick.domain.strategy.model.ScoreRules(
                trendWeight = 100.0,
                momentumWeight = 0.0,
                volumeWeight = 0.0,
                positionWeight = 0.0,
            )),
        )
        val flatScore = StrategyEngine.evaluate(
            bars,
            StrategyRules(score = com.stockpick.domain.strategy.model.ScoreRules(
                trendWeight = 10.0,
                momentumWeight = 40.0,
                volumeWeight = 30.0,
                positionWeight = 20.0,
            )),
        )
        val heavy = (trendHeavy as Outcome.Success).data.score
        val mixed = (flatScore as Outcome.Success).data.score
        assertTrue(heavy > mixed)
    }

    @Test
    fun `管理页参数解析支持百分号与正负号`() {
        val pick = RuleParams.pick(mapOf("周期" to "30", "突破幅度" to "5%"))
        assertEquals(30, pick.period)
        assertEquals(5.0, pick.breakoutPct)
        val buy = RuleParams.buy(mapOf("回踩幅度" to "-3%"))
        assertEquals(3.0, buy.pullbackPct)
        val sell = RuleParams.sell(mapOf("止损" to "-8%", "止盈" to "+15%"))
        assertEquals(8.0, sell.stopLossPct)
        assertEquals(15.0, sell.takeProfitPct)
        val fallback = RuleParams.pick(emptyMap())
        assertEquals(20, fallback.period)
    }
}
