@file:Suppress("TooManyFunctions")

package com.stockpick.domain.strategy

import com.stockpick.domain.strategy.engine.FactorCalculator
import com.stockpick.domain.strategy.engine.RuleEvaluator
import com.stockpick.domain.strategy.engine.StrategyEngine
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.IndexFacts
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.StrategyRules
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * 个股模式条件（M35）：近 5 日涨幅窗口 + 大盘环境档。
 *
 * 这两组条件的存在意义是「把回测里挖出来的模式原样搬进 App」——
 * 所以测试要盯住两件事：条件真的会拦人；拦的时候说得清是哪个条件、差多少。
 * 数据缺失（指数没取到）时必须明确拦下并说明，不能默默放行。
 */
class ModeConditionTest {
    private val day0: LocalDate = LocalDate.of(2026, 9, 1)

    private fun bar(offset: Int, close: Double, volume: Long = 10_000L): DailyBar = DailyBar(
        date = day0.plusDays(offset.toLong()),
        open = close,
        high = close * 1.01,
        low = close * 0.99,
        close = close,
        volume = volume,
        amount = close * volume,
    )

    /** 62 根 10 元平台 + 最后 3 根小涨，收盘 10.3：均线口径成立、5 日涨幅约 3%。 */
    private fun climbingBars(): List<DailyBar> {
        val flat = List(62) { bar(it, 10.0) }
        val tail = listOf(bar(62, 10.1), bar(63, 10.2), bar(64, 10.3))
        return flat + tail
    }

    private fun pick(rules: PickRules) = rules

    private fun failure(rules: PickRules, index: IndexFacts? = null): String? {
        val bars = climbingBars()
        val metrics = FactorCalculator.metrics(bars, FactorCalculator.PRIOR_HIGH_DEFAULT)
        val close = bars.last().close
        return RuleEvaluator.pickFailure(bars, metrics, close, 0.98, rules, index)
    }

    @Test
    fun `大盘距MA20不足时拦下并给出实际值`() {
        val rules = PickRules(enabled = true, lookback = 0, breakoutPct = 0.0, indexMa20DistMinPct = 2.33)
        val note = failure(rules, IndexFacts(changePct = 0.5, ma20DistPct = 1.10))
        assertNotNull(note)
        assertTrue(note!!.contains("沪深300"), "理由要指明是哪个指数：$note")
        assertTrue(note.contains("1.1"), "理由要给出实际值：$note")
    }

    @Test
    fun `大盘站上阈值时放行`() {
        val rules = PickRules(enabled = true, lookback = 0, breakoutPct = 0.0, indexMa20DistMinPct = 2.33)
        assertNull(failure(rules, IndexFacts(changePct = 0.5, ma20DistPct = 2.90)))
    }

    @Test
    fun `指数缺失时不放行而是说明缺失`() {
        val rules = PickRules(enabled = true, lookback = 0, breakoutPct = 0.0, indexChangeMinPct = 0.0)
        val note = failure(rules, null)
        assertNotNull(note)
        assertTrue(note!!.contains("大盘数据缺失"), note)
    }

    @Test
    fun `5日涨幅上限会被执行`() {
        // 收盘 10.3 对 5 日前 10.0 → 约 +3%；上限设 1% 必然拦下
        val rules = PickRules(enabled = true, lookback = 0, breakoutPct = 0.0, change5MaxPct = 1.0)
        val note = failure(rules, null)
        assertNotNull(note)
        assertTrue(note!!.startsWith("5日涨幅"), note)
    }

    @Test
    fun `5日涨幅区间内放行`() {
        val rules = PickRules(
            enabled = true,
            lookback = 0,
            breakoutPct = 0.0,
            change5MinPct = 1.0,
            change5MaxPct = 5.0,
        )
        assertNull(failure(rules, null))
    }

    @Test
    fun `引擎把大盘快照继续传给选股判定`() {
        val series = KlineSeries(code = "002281.SZ", name = "光迅科技", bars = climbingBars())
        val rules = StrategyRules(
            pick = PickRules(enabled = true, lookback = 0, breakoutPct = 0.0, indexMa20DistMinPct = 2.33),
        )
        val weak = StrategyEngine.evaluate(series, rules, index = IndexFacts(ma20DistPct = 0.5))
        val strong = StrategyEngine.evaluate(series, rules, index = IndexFacts(ma20DistPct = 3.0))
        assertFalse(weak.dataOrNull()!!.passed, "大盘不强时不该入选")
        assertTrue(strong.dataOrNull()!!.passed, "大盘强时应当入选")
    }
}

/** Outcome 取值的小助手：测试里只关心成功分支。 */
private fun <T> com.stockpick.core.common.Outcome<T>.dataOrNull(): T? =
    (this as? com.stockpick.core.common.Outcome.Success)?.data
