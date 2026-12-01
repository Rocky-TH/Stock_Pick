package com.stockpick.domain.strategy

import com.stockpick.domain.strategy.engine.FilterEvaluator
import com.stockpick.domain.strategy.engine.StrategyEngine
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.FilterRules
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.RuleParams
import com.stockpick.domain.strategy.model.StrategyMetrics
import com.stockpick.domain.strategy.model.StrategyRules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

private const val YI = 100_000_000.0

/** 指标样例：只有筛选关心的字段有值。 */
@Suppress("LongParameterList") // 测试夹具：每个字段单独给默认值，便于只改关心的那一项
private fun metrics(
    amount: Double = 2.0 * YI,
    volRatio: Double = 1.5,
    drawdownPct: Double = -5.0,
    ma5: Double = 10.0,
    ma20: Double = 9.5,
    ma60: Double = 9.0,
) = StrategyMetrics(
    ma5 = ma5,
    ma20 = ma20,
    ma60 = ma60,
    volRatio = volRatio,
    position = 0.8,
    momentum5 = 0.05,
    trend = 0.03,
    amount = amount,
    drawdownPct = drawdownPct,
)

/** 70 根平盘 10 元，最后一根给 [lastClose]；成交量按 5000 手，成交额按 1 亿档。 */
private fun series(lastClose: Double, volumes: Long = 5_000L): KlineSeries {
    val start = LocalDate.of(2026, 8, 1)
    val bars = (0 until 69).map { index -> bar(start.plusDays(index.toLong()), 10.0, 5_000L) } +
        bar(start.plusDays(69), lastClose, volumes)
    return KlineSeries(code = "600519.SH", name = "样例", bars = bars)
}

private fun bar(date: LocalDate, close: Double, volume: Long) = DailyBar(
    date = date,
    open = close,
    high = close * 1.01,
    low = close * 0.99,
    close = close,
    volume = volume,
    amount = close * volume * 100,
)

class FilterEvaluatorTest {
    @Test
    fun `未启用的条件一律放行`() {
        assertNull(FilterEvaluator.reject(metrics(), changePct = 1.0, rules = FilterRules(enabled = false)))
    }

    @Test
    fun `只打开开关但条件全空时不淘汰任何票`() {
        assertNull(FilterEvaluator.reject(metrics(), changePct = 99.0, rules = FilterRules(enabled = true)))
    }

    @Test
    fun `成交额不足给出带单位的理由`() {
        val rules = FilterRules(enabled = true, minAmount = 3.0 * YI)
        val reason = FilterEvaluator.reject(metrics(amount = 0.8 * YI), changePct = 1.0, rules)
        assertEquals("成交额 0.8 亿 < 3.0 亿", reason)
    }

    @Test
    fun `涨幅区间上下限都拦`() {
        val rules = FilterRules(enabled = true, minChangePct = -3.0, maxChangePct = 5.0)
        assertTrue(FilterEvaluator.reject(metrics(), -6.0, rules)?.startsWith("涨幅 -6.0% < -3.0%") == true)
        assertTrue(FilterEvaluator.reject(metrics(), 9.9, rules)?.startsWith("涨幅 9.9% > 5.0%") == true)
        assertNull(FilterEvaluator.reject(metrics(), 2.0, rules))
    }

    @Test
    fun `量比与回撤同时不达标时理由用分号串起来`() {
        val rules = FilterRules(enabled = true, minVolRatio = 1.2, maxDrawdownPct = 10.0)
        val reason = FilterEvaluator.reject(metrics(volRatio = 0.8, drawdownPct = -25.0), 1.0, rules)
        assertEquals("量比 0.8 < 1.2；回撤 25.0% > 10.0%", reason)
    }

    @Test
    fun `要求均线多头时死叉被淘汰`() {
        val rules = FilterRules(enabled = true, requireBull = true)
        val reason = FilterEvaluator.reject(metrics(ma5 = 9.0, ma20 = 9.5, ma60 = 9.0), 1.0, rules)
        assertEquals("均线非多头（MA5/MA20/MA60）", reason)
        assertNull(FilterEvaluator.reject(metrics(ma5 = 10.0, ma20 = 9.5, ma60 = 9.0), 1.0, rules))
    }

    @Test
    fun `引擎把条件与选股取交集`() {
        // 平盘 70 根不会命中均线突破；这里关掉选股策略，只看条件
        val pass = StrategyEngine.evaluate(
            series(11.0, volumes = 50_000L),
            StrategyRules(pick = com.stockpick.domain.strategy.model.PickRules(enabled = false)),
        )
        val passResult = (pass as com.stockpick.core.common.Outcome.Success).data
        assertTrue(passResult.passed)
        assertNull(passResult.filterNote)

        val rules = StrategyRules(
            pick = com.stockpick.domain.strategy.model.PickRules(enabled = false),
            filter = FilterRules(enabled = true, minVolRatio = 5.0),
        )
        val rejected = StrategyEngine.evaluate(series(11.0, volumes = 5_000L), rules)
        val rejectedResult = (rejected as com.stockpick.core.common.Outcome.Success).data
        assertFalse(rejectedResult.passed)
        assertTrue(rejectedResult.filterNote?.contains("量比") == true)
    }

    @Test
    fun `管理页条件参数按亿与百分号解析`() {
        val rules = RuleParams.filter(
            mapOf(
                "成交额下限(亿)" to "2",
                "涨幅上限(%)" to "+7%",
                "量比下限" to "1.5",
                "回撤上限(%)" to "12",
                "均线多头" to "1",
            ),
        )
        assertTrue(rules.enabled)
        assertEquals(2.0 * YI, rules.minAmount)
        assertEquals(7.0, rules.maxChangePct)
        assertEquals(1.5, rules.minVolRatio)
        assertEquals(12.0, rules.maxDrawdownPct)
        assertTrue(rules.requireBull)

        // 只写"均线多头=0"时其它条件为空，不应改变结果
        val off = RuleParams.filter(mapOf("均线多头" to "0"))
        assertFalse(off.anyCondition)
    }
}
