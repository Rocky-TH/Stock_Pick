package com.stockpick.domain.strategy.engine

import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.HintKind
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.RuleParams
import com.stockpick.domain.strategy.model.RuleSpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** 一根日线：默认最高/最低按收盘 ±1% 铺开，方便直接构造成交量形态。 */
@Suppress("LongParameterList") // 构造日线就是把字段摊开
private fun bar(
    date: LocalDate,
    close: Double,
    volume: Long = 10_000L,
    open: Double = close,
    high: Double = close * 1.01,
    low: Double = close * 0.99,
): DailyBar = DailyBar(
    date = date,
    open = open,
    high = high,
    low = low,
    close = close,
    volume = volume,
    amount = close * volume,
)

private val DAY0: LocalDate = LocalDate.of(2026, 9, 1)

/** 62 根平盘（10 元）+ 最后一根放量突破：收 10.5、量 3.2 倍、收在最高附近、涨 5%。 */
private fun breakoutBars(): List<DailyBar> {
    val flat = List(62) { bar(DAY0.plusDays(it.toLong()), 10.0) }
    return flat + bar(DAY0.plusDays(62), 10.5, volume = 40_000L, open = 10.1, high = 10.52, low = 10.0)
}

private fun series(bars: List<DailyBar> = breakoutBars()): KlineSeries =
    KlineSeries("600519", "贵州茅台", bars)

/** 与 M10 出厂「放量突破」同口径的一条选股策略。 */
private val PICK_SPEC = RuleSpec(
    id = "stg-pick",
    name = "放量突破",
    kind = HintKind.PICK,
    params = mapOf(
        "突破天数" to "60",
        "突破幅度" to "0.5%",
        "量能倍数" to "3.0",
        "量能上限" to "6.0",
        "涨幅下限" to "3",
        "涨幅上限" to "7",
        "收盘分位" to "0.5",
        "连涨上限" to "4",
    ),
)

class HintEvaluatorTest {
    @Test
    fun `选股命中时提示口径而不是空理由`() {
        val hint = HintEvaluator.build(series(), listOf(PICK_SPEC)).single()
        assertEquals(HintKind.PICK, hint.kind)
        assertEquals("命中", hint.verdict)
        assertTrue(hint.hit)
        assertTrue(hint.detail.orEmpty().contains("60日新高"))
    }

    @Test
    fun `选股未命中给出量能差多少`() {
        val bars = breakoutBars().toMutableList()
        bars[bars.lastIndex] = bars.last().copy(volume = 12_000L)
        val hint = HintEvaluator.build(series(bars), listOf(PICK_SPEC)).single()
        assertEquals("未命中", hint.verdict)
        assertFalse(hint.hit)
        assertTrue(hint.detail.orEmpty().contains("量能"), "实际理由：${hint.detail}")
    }

    @Test
    fun `选股未命中给出连涨超限`() {
        // 62 根平盘后连拉 5 天（10.05/10.10/10.15/10.19/10.50），连涨上限 4 应被拦下
        val bars = breakoutBars().toMutableList()
        val start = 58
        listOf(10.05, 10.10, 10.15, 10.19).forEachIndexed { index, close ->
            bars[start + index] = bar(DAY0.plusDays((start + index).toLong()), close)
        }
        val hint = HintEvaluator.build(series(bars), listOf(PICK_SPEC)).single()
        assertEquals("未命中", hint.verdict)
        assertTrue(hint.detail.orEmpty().contains("连涨"), "实际理由：${hint.detail}")
    }

    @Test
    fun `两条卖出策略各自给结论`() {
        // 成本 10.0、现价 10.5（+5%）：宽止盈 5.5% 还没到，短止盈 2.5% 已触发
        val wide = RuleSpec("sell-wide", "短线快打", HintKind.SELL, mapOf("止盈" to "+5.5%", "止损" to "-6%"))
        val short = RuleSpec("sell-short", "1~4日短线", HintKind.SELL, mapOf("止盈" to "+2.5%", "止损" to "-3%"))
        val hints = HintEvaluator.build(series(), listOf(wide, short), costPrice = 10.0)
        assertEquals(2, hints.size)
        assertEquals("未触发", hints[0].verdict)
        assertFalse(hints[0].hit)
        assertEquals("触发止盈", hints[1].verdict)
        assertTrue(hints[1].hit)
        assertTrue(hints[1].detail.orEmpty().contains("止盈2.5%"))
        // 三条实际价位要摆出来，否则得自己按百分比心算线在哪
        assertTrue(hints[1].detail.orEmpty().contains("成本 10.00"), "实际理由：${hints[1].detail}")
        assertTrue(hints[1].detail.orEmpty().contains("止损 9.70"), "实际理由：${hints[1].detail}")
        assertTrue(hints[1].detail.orEmpty().contains("止盈 10.25"), "实际理由：${hints[1].detail}")
    }

    @Test
    fun `打分策略各算各的分数`() {
        val zero = RuleSpec(
            "score-zero",
            "全零权重",
            HintKind.SCORE,
            mapOf("趋势" to "0", "动量" to "0", "量能" to "0", "位置" to "0", "突破" to "0", "量能爆发" to "0"),
        )
        val breakout = RuleSpec(
            "score-breakout",
            "突破强度",
            HintKind.SCORE,
            mapOf("突破" to "30", "量能爆发" to "35", "动量" to "20", "位置" to "15"),
        )
        val hints = HintEvaluator.build(series(), listOf(zero, breakout))
        assertEquals("0.0 分", hints[0].verdict)
        assertFalse(hints[0].hit)
        assertTrue(hints[1].verdict.removeSuffix(" 分").toDouble() > 0.0)
        // 理由要按维度拆开并给出到门槛差多少，只写权重看不出哪一维拖后腿
        assertTrue(hints[1].detail.orEmpty().contains("突破"), "实际理由：${hints[1].detail}")
        assertTrue(hints[1].detail.orEmpty().contains("差"), "实际理由：${hints[1].detail}")
        assertTrue(hints[0].detail.orEmpty().contains("权重全为 0"), "实际理由：${hints[0].detail}")
    }

    @Test
    fun `买入次日开盘只提示执行口径`() {
        val spec = RuleSpec(
            "buy-next",
            "突破买入",
            HintKind.BUY,
            mapOf("方式" to "次日开盘", "最大高开" to "0%", "低开幅度" to "-1%"),
        )
        val hint = HintEvaluator.build(series(), listOf(spec)).single()
        assertEquals("次日开盘执行", hint.verdict)
        assertFalse(hint.hit)
        assertTrue(hint.detail.orEmpty().contains("低开≥1%"))
    }

    @Test
    fun `条件筛选提示淘汰理由`() {
        val spec = RuleSpec(
            "filter-basic",
            "成交额与量能",
            HintKind.FILTER,
            mapOf("成交额下限(亿)" to "5", "量比下限" to "1.0"),
        )
        val hint = HintEvaluator.build(series(), listOf(spec)).single()
        assertEquals("未通过", hint.verdict)
        assertTrue(hint.detail.orEmpty().contains("成交额"), "实际理由：${hint.detail}")
    }

    @Test
    fun `停用策略不进入提示`() {
        val disabled = PICK_SPEC.copy(id = "off", enabled = false)
        assertTrue(HintEvaluator.build(series(), listOf(disabled)).isEmpty())
    }

    @Test
    fun `日线不足时不给提示`() {
        val few = List(20) { bar(DAY0.plusDays(it.toLong()), 10.0) }
        assertTrue(HintEvaluator.build(series(few), listOf(PICK_SPEC)).isEmpty())
    }

    @Test
    fun `pickFailure 通过时为空`() {
        val bars = breakoutBars()
        val metrics = FactorCalculator.metrics(bars, 60)
        val failure = RuleEvaluator.pickFailure(
            bars,
            metrics,
            bars.last().close,
            5.0,
            RuleParams.pick(PICK_SPEC.params),
        )
        assertNull(failure)
    }
}