package com.stockpick.domain.strategy.tool

import com.stockpick.domain.strategy.engine.FactorCalculator
import com.stockpick.domain.strategy.engine.RuleEvaluator
import com.stockpick.domain.strategy.model.DailyBar
import com.stockpick.domain.strategy.model.PickRules
import java.time.LocalDate
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [BarTable] 是参数搜索用的快速通道，必须与 [RuleEvaluator] 逐条同口径；
 * 这里用随机样本 + 多组参数把两套实现钉在一起，避免搜索出来的最优参数
 * 到了引擎里因为口径差异变成另一回事。
 */
class ToolSignalsTest {
    private val params = listOf(
        PickRules(lookback = 60, breakoutPct = 0.5, volumeMultiple = 3.0, volumeMaxMultiple = 6.0,
            changeMinPct = 3.0, changeMaxPct = 7.0, closePosMin = 0.5,
            ma20DistMinPct = 6.0, ma20DistMaxPct = 15.0, maxUpStreak = 4),
        PickRules(lookback = 20, breakoutPct = 0.3, volumeMultiple = 1.3, changeMinPct = 1.0,
            changeMaxPct = 5.0, closePosMin = 0.6, ma20DistMaxPct = 10.0, maxUpStreak = 5),
        PickRules(lookback = 0, breakoutPct = 3.0),
        PickRules(lookback = 30, breakoutPct = 0.0, volumeMultiple = 1.5, volumeMaxMultiple = 4.0,
            maxRangePct = 8.0),
    )

    @Test
    fun `指标与引擎同口径`() {
        val table = table(seed = 7)
        for (index in 61 until table.size) {
            val window = table.bars.subList(0, index + 1)
            val expected = FactorCalculator.metrics(window, 20)
            val actual = table.metrics(index, 20)
            assertEquals(expected.ma5, actual.ma5, 1e-9, "ma5@$index")
            assertEquals(expected.ma20, actual.ma20, 1e-9, "ma20@$index")
            assertEquals(expected.ma60, actual.ma60, 1e-9, "ma60@$index")
            assertEquals(expected.volRatio, actual.volRatio, 1e-9, "volRatio@$index")
            assertEquals(expected.priorHigh, actual.priorHigh, 1e-9, "priorHigh@$index")
            assertEquals(expected.closePos, actual.closePos, 1e-9, "closePos@$index")
            assertEquals(expected.avgVolume20, actual.avgVolume20, 1e-9, "avgVolume20@$index")
            assertEquals(expected.drawdownPct, actual.drawdownPct, 1e-9, "drawdown@$index")
            assertEquals(expected.position, actual.position, 1e-9, "position@$index")
        }
    }

    @Test
    fun `选股判定与引擎逐条一致`() {
        var hits = 0
        for (seed in 1..3) {
            val table = table(seed = seed)
            for (pick in params) {
                val days = pick.lookback.coerceAtLeast(1)
                for (index in 61 until table.size) {
                    val window = table.bars.subList(0, index + 1)
                    val metrics = FactorCalculator.metrics(window, days)
                    val change = (table.closeAt(index) / table.closeAt(index - 1) - 1.0) * 100.0
                    val expected = RuleEvaluator.pickPassed(window, metrics, table.closeAt(index), change, pick)
                    assertEquals(expected, table.pickHit(index, pick, days), "seed=$seed index=$index $pick")
                    if (expected) hits += 1
                }
            }
        }
        assertTrue(hits > 0, "随机样本里至少要命中几次，否则等价性没被真正覆盖")
    }

    private fun table(seed: Int): BarTable {
        val random = Random(seed)
        var price = 12.0
        val bars = (0 until 160).map { day ->
            val drift = random.nextDouble(-0.045, 0.05)
            val open = price * (1.0 + random.nextDouble(-0.01, 0.01))
            price = (price * (1.0 + drift)).coerceAtLeast(1.0)
            val close = price
            val high = maxOf(open, close) * (1.0 + random.nextDouble(0.0, 0.02))
            val low = minOf(open, close) * (1.0 - random.nextDouble(0.0, 0.02))
            val volume = (20_000 + random.nextInt(0, 300_000)).toLong()
            DailyBar(
                date = LocalDate.of(2026, 3, 2).plusDays(day.toLong()),
                open = open,
                high = high,
                low = low,
                close = close,
                volume = volume,
                amount = close * volume * 100.0,
                turnoverRate = random.nextDouble(0.5, 12.0),
            )
        }
        return BarTable("TEST.SH", bars)
    }
}
