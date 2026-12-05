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
    fun `量能超过上限不命中`() {
        // 20 日均量含当日（与回测脚本同口径）：8 万手摊进均量后是 5.9 倍，
        // 上限收到 5 倍就挡掉，关闭上限（0）则放行
        val bars = breakoutBars().toMutableList()
        bars[bars.lastIndex] = bars.last().copy(volume = 80_000L)
        assertFalse(picked(bars, rules().pick.copy(volumeMaxMultiple = 5.0)))
        assertTrue(picked(bars, rules().pick.copy(volumeMaxMultiple = 0.0)))
        assertTrue(picked(bars, rules().pick.copy(volumeMaxMultiple = 6.0)))
    }

    @Test
    fun `收盘离20日线太远不命中`() {
        // 收盘 10.5 距 20 日线约 +4%：低于 6% 的下限，说明还没真正启动
        assertFalse(picked(breakoutBars(), rules().pick.copy(ma20DistMinPct = 6.0)))

        // 下限放到 3% 就通过；再要求不超过 5% 也仍然通过（实测距 MA20 约 4.7%）
        assertTrue(picked(breakoutBars(), rules().pick.copy(ma20DistMinPct = 3.0)))
        assertTrue(picked(breakoutBars(), rules().pick.copy(ma20DistMinPct = 3.0, ma20DistMaxPct = 5.0)))
        // 上限收到 2% 就应该被挡掉
        assertFalse(picked(breakoutBars(), rules().pick.copy(ma20DistMaxPct = 2.0)))
    }

    @Test
    fun `连涨超过上限不命中`() {
        // 10.0 平盘 62 根后连涨 5 天：10.05/10.10/10.15/10.20/10.52，最后一天涨幅 3.1% 放量突破
        val flat = List(62) { bar(DAY0.plusDays(it.toLong()), 10.0) }
        val climb = (1..4).map { i ->
            val c = 10.0 + i * 0.05
            bar(DAY0.plusDays(61L + i), c, open = c, high = c, low = c)
        }
        val last = bar(DAY0.plusDays(66), 10.52, volume = 32_000L, open = 10.2, high = 10.55, low = 10.2)
        val bars = flat + climb + last
        assertFalse(picked(bars, rules().pick.copy(maxUpStreak = 4)))
        assertTrue(picked(bars, rules().pick.copy(maxUpStreak = 5)))
        assertTrue(picked(bars, rules().pick.copy(maxUpStreak = 0)))
    }

    @Test
    fun `振幅超过上限不命中`() {
        // 突破日振幅 (10.52-10.0)/10.0 ≈ 5.2%
        assertFalse(picked(breakoutBars(), rules().pick.copy(maxRangePct = 4.0)))
        assertTrue(picked(breakoutBars(), rules().pick.copy(maxRangePct = 6.0)))
        assertTrue(picked(breakoutBars(), rules().pick.copy(maxRangePct = null)))
    }

    @Test
    fun `管理页参数解析支持新键`() {
        val pick = RuleParams.pick(
            mapOf(
                "突破天数" to "60",
                "量能倍数" to "3.0",
                "量能上限" to "6.0",
                "涨幅下限" to "3",
                "涨幅上限" to "7%",
                "收盘分位" to "0.5",
                "距MA20下限" to "6%",
                "距MA20上限" to "15%",
            ),
        )
        assertEquals(60, pick.lookback)
        assertEquals(3.0, pick.volumeMultiple)
        assertEquals(6.0, pick.volumeMaxMultiple)
        assertEquals(3.0, pick.changeMinPct)
        assertEquals(7.0, pick.changeMaxPct)
        assertEquals(0.5, pick.closePosMin)
        assertEquals(6.0, pick.ma20DistMinPct)
        assertEquals(15.0, pick.ma20DistMaxPct)

        val buy = RuleParams.buy(mapOf("方式" to "次日开盘", "最大高开" to "0%"))
        assertEquals(BuyMode.NEXT_OPEN, buy.mode)
        assertEquals(0.0, buy.maxGapPct)

        val lowOpen = RuleParams.buy(mapOf("方式" to "次日开盘", "低开幅度" to "-1%"))
        assertEquals(-1.0, lowOpen.minGapPct)

        val streak = RuleParams.pick(mapOf("连涨上限" to "4", "振幅上限" to "8"))
        assertEquals(4, streak.maxUpStreak)
        assertEquals(8.0, streak.maxRangePct)

        val sell = RuleParams.sell(mapOf("跌破均线" to "0", "止损" to "-6%", "持仓天数" to "20"))
        assertEquals(0, sell.breakMaDays)
        assertEquals(6.0, sell.stopLossPct)
        assertEquals(20, sell.holdingDays)
    }
}

class BacktestEngineTest {
    private val config = BacktestConfig(
        start = DAY0.plusDays(60),
        end = DAY0.plusDays(70),
        stopOnClose = false,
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
    fun `追高上限取买入规则 高开超过0%就不买`() {
        // 出厂预设追高上限是 0%：次日开盘 10.6 高于信号日收盘 10.5，即使只高开 1% 也放弃
        val bars = breakoutBars() +
            bar(DAY0.plusDays(63), 11.2, open = 10.6, high = 11.2, low = 10.55)
        val series = listOf(KlineSeries(code = "600519.SH", name = "测试股", bars = bars))
        val strict = rules().copy(buy = BuyRules(mode = BuyMode.NEXT_OPEN, maxGapPct = 0.0))
        assertTrue(BacktestEngine.run(series, strict, config).trades.isEmpty())
        // 同一根日线，上限放回 5% 就能成交
        assertEquals(1, BacktestEngine.run(series, rules(), config).trades.size)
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
        assertEquals(60, preset.pick.lookback)
        assertEquals(3.0, preset.pick.volumeMultiple)
        assertEquals(6.0, preset.pick.volumeMaxMultiple)
        assertEquals(0.5, preset.pick.closePosMin)
        assertEquals(7.0, preset.pick.changeMaxPct ?: 0.0)
        assertEquals(6.0, preset.pick.ma20DistMinPct)
        assertEquals(15.0, preset.pick.ma20DistMaxPct)
        assertEquals(5.5, preset.sell.takeProfitPct)
        assertEquals(6.0, preset.sell.stopLossPct)
        assertEquals(30, preset.sell.holdingDays)
        assertEquals(0, preset.sell.breakMaDays)
        assertEquals(BuyMode.NEXT_OPEN, preset.buy.mode)
        assertEquals(0.0, preset.buy.maxGapPct)
        assertEquals(4, preset.pick.maxUpStreak)
        assertEquals(-1.0, preset.buy.minGapPct)
    }

    @Test
    fun `低开不够就放弃这一笔`() {
        // 信号日收盘 10.5，要求开盘低开 1% 以上（≤10.395）
        val series = { open: Double ->
            listOf(
                KlineSeries(
                    code = "600519.SH",
                    name = "测试股",
                    bars = breakoutBars() +
                        bar(DAY0.plusDays(63), open + 0.2, open = open, high = open + 0.3, low = open - 0.1),
                ),
            )
        }
        val dipRule = rules().copy(buy = BuyRules(mode = BuyMode.NEXT_OPEN, maxGapPct = 5.0, minGapPct = -1.0))
        // 平开、高开都不算「低开 1%」
        assertTrue(BacktestEngine.run(series(10.5), dipRule, config).trades.isEmpty())
        assertTrue(BacktestEngine.run(series(10.45), dipRule, config).trades.isEmpty())
        // 低开 1.4% 才成交
        assertEquals(1, BacktestEngine.run(series(10.35), dipRule, config).trades.size)
        // 关掉低开要求后平开也买
        assertEquals(1, BacktestEngine.run(series(10.5), rules(), config).trades.size)
    }

    @Test
    fun `收盘价止损按收盘成交 盘中插针不扫损`() {
        // 盘中最低 9.0 已破 6% 止损位，但收盘 10.4 又拉回来：收盘价口径不算止损
        val bars = breakoutBars() +
            bar(DAY0.plusDays(63), 10.4, open = 10.0, high = 10.5, low = 9.0) +
            bar(DAY0.plusDays(64), 11.2, open = 10.4, high = 11.2, low = 10.3)
        val series = listOf(KlineSeries(code = "600519.SH", name = "测试股", bars = bars))
        val onClose = BacktestEngine.run(
            series,
            rules(),
            config.copy(stopOnClose = true),
        ).trades.single()
        assertEquals(ExitReason.TAKE_PROFIT, onClose.reason)

        val intraday = BacktestEngine.run(
            series,
            rules(),
            config.copy(stopOnClose = false),
        ).trades.single()
        assertEquals(ExitReason.STOP_LOSS, intraday.reason)
    }
}