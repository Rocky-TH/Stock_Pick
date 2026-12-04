@file:Suppress("TooManyFunctions")

package com.stockpick.domain.strategy

import com.stockpick.domain.strategy.engine.BacktestConfig
import com.stockpick.domain.strategy.engine.BacktestEngine
import com.stockpick.domain.strategy.engine.ExitReason
import com.stockpick.domain.strategy.engine.FactorCalculator
import com.stockpick.domain.strategy.engine.RuleEvaluator
import com.stockpick.domain.strategy.model.BuyMode
import com.stockpick.domain.strategy.model.BuyRules
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.KlineSeries
import com.stockpick.domain.strategy.model.PickRules
import com.stockpick.domain.strategy.model.RuleParams
import com.stockpick.domain.strategy.model.ScoreRules
import com.stockpick.domain.strategy.model.SellRules
import com.stockpick.domain.strategy.model.SignalTag
import com.stockpick.domain.strategy.model.StrategyRules
import com.stockpick.domain.strategy.tool.BacktestCli
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** 一根日线：收盘 [close]，可指定开盘/最高/最低与量能。 */
@Suppress("LongParameterList") // 构造日线就是把字段摊开，写死了反而不直观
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

/** 62 根平盘（10 元）+ 最后一根「放量突破」：收盘 10.5、量 3 倍、收在最高附近。 */
private fun breakoutBars(): List<DailyBar> {
    val flat = List(62) { bar(DAY0.plusDays(it.toLong()), 10.0) }
    return flat + bar(
        DAY0.plusDays(62),
        10.5,
        volume = 32_000L,
        open = 10.1,
        high = 10.52,
        low = 10.0,
    )
}

private fun rules(
    pick: PickRules = PickRules(
        lookback = 10,
        breakoutPct = 0.5,
        volumeMultiple = 2.0,
        changeMinPct = 2.0,
        changeMaxPct = 9.5,
        closePosMin = 0.85,
    ),
): StrategyRules = StrategyRules(
    pick = pick,
    buy = BuyRules(mode = BuyMode.NEXT_OPEN, maxGapPct = 5.0),
    sell = SellRules(stopLossPct = 8.0, takeProfitPct = 5.5, holdingDays = 3, breakMaDays = 5),
    score = ScoreRules(
        trendWeight = 0.0,
        momentumWeight = 20.0,
        volumeWeight = 0.0,
        positionWeight = 15.0,
        breakoutWeight = 30.0,
        surgeWeight = 35.0,
    ),
)

private fun picked(bars: List<DailyBar>, pick: PickRules = rules().pick): Boolean {
    val metrics = FactorCalculator.metrics(bars, pick.lookback)
    val close = bars.last().close
    val change = (close / bars[bars.size - 2].close - 1.0) * 100.0
    return RuleEvaluator.pickPassed(bars, metrics, close, change, pick)
}

class BreakoutStrategyTest {
    @Test
    fun `放量突破命中`() {
        assertTrue(picked(breakoutBars()))
    }

    @Test
    fun `量能不足不命中`() {
        val bars = breakoutBars().toMutableList()
        bars[bars.lastIndex] = bars.last().copy(volume = 12_000L)
        assertFalse(picked(bars))
    }

    @Test
    fun `涨幅超过上限不命中`() {
        // 收盘 11.0（+10%）超过 9.5% 上限——涨停附近不追
        val bars = breakoutBars().toMutableList()
        bars[bars.lastIndex] = bar(DAY0.plusDays(62), 11.0, 32_000L, 10.1, 11.02, 10.4)
        assertFalse(picked(bars))
    }

    @Test
    fun `收盘没站在振幅上方不命中`() {
        // 同样收 10.5，但最高冲到 11.2，收盘分位只有 0.25
        val bars = breakoutBars().toMutableList()
        bars[bars.lastIndex] = bar(DAY0.plusDays(62), 10.5, 32_000L, 10.1, 11.2, 10.0)
        assertFalse(picked(bars))
    }

    @Test
    fun `收盘分位与突破强度进入打分`() {
        val metrics = FactorCalculator.metrics(breakoutBars(), 10)
        assertTrue(metrics.closePos > 0.85)
        assertTrue(metrics.priorHigh in 10.0..10.2)
        val score = FactorCalculator.score(metrics, rules().score)
        assertTrue(score in 0.0..100.0)
        assertTrue(score > 50.0)
    }

    @Test
    fun `次日开盘买入不产生回踩买点`() {
        val result = RuleEvaluator.buyHit(
            FactorCalculator.metrics(breakoutBars(), 10),
            breakoutBars().last().close,
            BuyRules(mode = BuyMode.NEXT_OPEN),
        )
        assertFalse(result)
    }

    @Test
    fun `跌破均线给出破线信号且不与止损重复`() {
        // 成本模拟为 3 日前收盘 10 元；收盘 9.4 → -6%，未触 -8% 止损，但跌破 MA5
        val bars = List(62) { bar(DAY0.plusDays(it.toLong()), 10.0) } +
            bar(DAY0.plusDays(62), 9.4) +
            bar(DAY0.plusDays(63), 9.3)
        val tags = RuleEvaluator.sellHits(bars, SellRules(stopLossPct = 8.0, holdingDays = 3, breakMaDays = 5))
        assertTrue(SignalTag.SELL_BREAK in tags)
        assertFalse(SignalTag.SELL_STOP in tags)
    }

    @Test
    fun `管理页参数解析支持新键`() {
        val pick = RuleParams.pick(
            mapOf(
                "突破天数" to "10",
                "量能倍数" to "2.0",
                "涨幅上限" to "9.5%",
                "收盘分位" to "0.85",
            ),
        )
        assertEquals(10, pick.lookback)
        assertEquals(2.0, pick.volumeMultiple)
        assertEquals(9.5, pick.changeMaxPct)
        assertEquals(0.85, pick.closePosMin)
        val buy = RuleParams.buy(mapOf("方式" to "次日开盘", "最大高开" to "5%"))
        assertEquals(BuyMode.NEXT_OPEN, buy.mode)
        assertEquals(5.0, buy.maxGapPct)
        val sell = RuleParams.sell(mapOf("跌破均线" to "5", "止损" to "-8%", "持仓天数" to "3"))
        assertEquals(5, sell.breakMaDays)
        assertEquals(8.0, sell.stopLossPct)
        assertEquals(3, sell.holdingDays)
    }
}

class BacktestEngineTest {
    private val config = BacktestConfig(
        start = DAY0.plusDays(60),
        end = DAY0.plusDays(70),
    )

    private fun run(after: List<DailyBar>): List<com.stockpick.domain.strategy.engine.BacktestTrade> {
        val bars = breakoutBars() + after
        val series = listOf(KlineSeries(code = "600519.SH", name = "测试股", bars = bars))
        return BacktestEngine.run(series, rules(), config).trades
    }

    @Test
    fun `次日开盘入场并在止盈价成交`() {
        val trades = run(
            listOf(bar(DAY0.plusDays(63), 11.2, open = 10.6, high = 11.2, low = 10.55)),
        )
        assertEquals(1, trades.size)
        val trade = trades.single()
        assertEquals(DAY0.plusDays(63), trade.entryDate)
        assertEquals(10.6, trade.entryPrice)
        assertEquals(ExitReason.TAKE_PROFIT, trade.reason)
        // 止盈 +5.5% 扣掉 0.25% 双边成本 → +5.25%，正好达到「≥5%」口径
        assertEquals(0.0525, trade.netReturn, 1e-6)
    }

    @Test
    fun `高开超过上限就放弃`() {
        val trades = run(
            listOf(bar(DAY0.plusDays(63), 11.6, open = 11.3, high = 11.8, low = 11.2)),
        )
        assertTrue(trades.isEmpty())
    }

    @Test
    fun `先判止损再判止盈`() {
        val trades = run(
            listOf(bar(DAY0.plusDays(63), 9.7, open = 10.6, high = 10.7, low = 9.6)),
        )
        assertEquals(ExitReason.STOP_LOSS, trades.single().reason)
        assertEquals(-0.0825, trades.single().netReturn, 1e-6)
    }

    @Test
    fun `找不到次日开盘就不开仓`() {
        val bars = breakoutBars()
        val series = listOf(KlineSeries(code = "600519.SH", name = "测试股", bars = bars))
        assertTrue(BacktestEngine.run(series, rules(), config).trades.isEmpty())
    }

    @Test
    fun `统计口径按净收益计算占比与胜率`() {
        val bars = breakoutBars() +
            bar(DAY0.plusDays(63), 11.2, open = 10.6, high = 11.2, low = 10.55) +
            bar(DAY0.plusDays(64), 10.7, open = 10.6, high = 10.7, low = 10.5)
        val series = listOf(KlineSeries(code = "600519.SH", name = "测试股", bars = bars))
        val stats = BacktestEngine.run(series, rules(), config)
        assertEquals(1, stats.trades.size)
        assertEquals(1.0, stats.hitFiveRate)
        assertEquals(1.0, stats.winRate)
        assertTrue(stats.averageReturn > 0.05)
        assertEquals(1, stats.byReason[ExitReason.TAKE_PROFIT]?.size)
    }

    @Test
    fun `出厂预设就是回测验证过的那一套`() {
        val preset = BacktestCli.breakoutRules()
        assertEquals(10, preset.pick.lookback)
        assertEquals(2.0, preset.pick.volumeMultiple)
        assertEquals(0.85, preset.pick.closePosMin)
        assertEquals(9.5, preset.pick.changeMaxPct ?: 0.0)
        assertEquals(5.5, preset.sell.takeProfitPct)
        assertEquals(8.0, preset.sell.stopLossPct)
        assertEquals(3, preset.sell.holdingDays)
        assertEquals(5, preset.sell.breakMaDays)
        assertEquals(BuyMode.NEXT_OPEN, preset.buy.mode)
    }
}