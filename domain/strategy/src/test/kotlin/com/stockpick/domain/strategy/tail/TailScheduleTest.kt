package com.stockpick.domain.strategy.tail

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * 时间口径：14:30 扫描、09:30 处置的下一触发点与窗口判断。
 *
 * 固定用 2026-12-24（周四）~ 2026-12-28（周一）这一周做基准，避免依赖当天日期。
 */
class TailScheduleTest {
    private val thursday = LocalDate.of(2026, 12, 24)
    private val friday = LocalDate.of(2026, 12, 25)
    private val monday = LocalDate.of(2026, 12, 28)

    private fun epoch(date: LocalDate, clock: String): Long = TailSchedule.epochOf(date, clock)

    @Test
    fun `周四上午排在当天十四点半`() {
        val next = TailSchedule.nextScanAt(epoch(thursday, "10:00"))
        assertEquals(epoch(thursday, "14:30"), next)
    }

    @Test
    fun `周四收盘后排到周五十四点半`() {
        val next = TailSchedule.nextScanAt(epoch(thursday, "15:10"))
        assertEquals(epoch(friday, "14:30"), next)
    }

    @Test
    fun `周五收盘后跳过周末排到周一`() {
        val next = TailSchedule.nextScanAt(epoch(friday, "16:00"))
        assertEquals(epoch(monday, "14:30"), next)
    }

    @Test
    fun `扫描刚跑完不会再排到同一时刻`() {
        val justAfter = epoch(thursday, "14:30") + 1_000L
        assertTrue(TailSchedule.nextScanAt(justAfter) > justAfter)
        assertEquals(epoch(friday, "14:30"), TailSchedule.nextScanAt(justAfter))
    }

    @Test
    fun `处置排在下一个交易日九点半`() {
        assertEquals(epoch(thursday, "09:30"), TailSchedule.nextExitAt(epoch(thursday, "08:00")))
        assertEquals(epoch(friday, "09:30"), TailSchedule.nextExitAt(epoch(thursday, "10:30")))
        assertEquals(epoch(monday, "09:30"), TailSchedule.nextExitAt(epoch(friday, "11:00")))
    }

    @Test
    fun `窗口判断只认交易日`() {
        assertTrue(TailSchedule.inScanWindow(epoch(thursday, "14:35")))
        assertFalse(TailSchedule.inScanWindow(epoch(thursday, "14:20")))
        assertTrue(TailSchedule.inExitWindow(epoch(thursday, "09:45")))
        assertFalse(TailSchedule.inExitWindow(epoch(thursday, "10:05")))
        assertFalse(TailSchedule.inScanWindow(epoch(LocalDate.of(2026, 12, 26), "14:40")))
    }

    @Test
    fun `距离下次扫描的毫秒数不为负`() {
        assertTrue(TailSchedule.untilScanMs(epoch(thursday, "14:31")) > 0L)
        assertTrue(TailSchedule.untilScanMs(epoch(thursday, "09:00")) > 0L)
    }

    @Test
    fun `文案写清是次一交易日的哪个时段`() {
        assertTrue(TailSchedule.scanClockText(0L).contains("14:30"))
        assertTrue(TailSchedule.exitClockText(0L).contains("09:30~10:00"))
    }

    @Test
    fun `时间写法宽容且非法值回落默认`() {
        assertEquals(epoch(thursday, "14:35"), TailSchedule.nextScanAt(epoch(thursday, "10:00"), "1435"))
        assertEquals(epoch(thursday, "14:30"), TailSchedule.nextScanAt(epoch(thursday, "10:00"), "25:99"))
    }
}
