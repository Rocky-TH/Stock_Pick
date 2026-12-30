package com.stockpick.domain.strategy.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** 大盘环境的判定口径：根数不足不算、均线取最近 N 根、涨跌幅按 N 日前收对比。 */
class MarketRegimeTest {
    private fun bars(closes: List<Double>): List<DailyBar> = closes.mapIndexed { index, close ->
        DailyBar(
            date = LocalDate.of(2026, 12, 1).plusDays(index.toLong()),
            open = close,
            high = close,
            low = close,
            close = close,
            volume = 100L,
            amount = close * 100.0,
        )
    }

    @Test
    fun `根数不足不下结论`() {
        assertNull(MarketRegime.of(bars(List(20) { 100.0 }), maDays = 20))
        assertNull(MarketRegime.of(emptyList()))
    }

    @Test
    fun `收盘站在均线上方为可参与`() {
        val closes = List(20) { 100.0 } + 110.0
        val regime = MarketRegime.of(bars(closes), maDays = 20)!!
        assertEquals(110.0, regime.close, 1e-9)
        // 最近 20 根：19 根 100 + 最后一根 110 → 均线 100.5
        assertEquals(100.5, regime.ma, 1e-9)
        assertTrue(regime.riskOn)
        // 基准是倒数第 21 根（100），涨 10%
        assertEquals(10.0, regime.changePct, 1e-6)
        assertTrue(regime.summary().contains("站上"))
    }

    @Test
    fun `收盘跌破均线提示降仓`() {
        val closes = List(20) { 100.0 } + 90.0
        val regime = MarketRegime.of(bars(closes), maDays = 20)!!
        assertFalse(regime.riskOn)
        assertEquals(-10.0, regime.changePct, 1e-6)
        assertTrue(regime.summary().contains("跌破"))
        assertTrue(regime.summary().contains("降低仓位"))
    }

    @Test
    fun `均线天数可配且取最近一段`() {
        val closes = listOf(50.0, 50.0, 60.0, 60.0, 60.0) + 60.0
        val regime = MarketRegime.of(bars(closes), maDays = 3)!!
        // 最近 3 根都是 60 → 均线 60，收盘 60 → 站上（等于算站上）
        assertEquals(60.0, regime.ma, 1e-9)
        assertTrue(regime.riskOn)
    }
}
