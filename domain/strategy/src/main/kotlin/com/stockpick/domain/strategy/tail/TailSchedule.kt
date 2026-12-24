package com.stockpick.domain.strategy.tail

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 尾盘战法的时间口径：14:30 扫描、次日 09:30~10:00 处置。
 *
 * 只做「下一个触发点」与「当前是否在窗口内」两类纯计算，不碰 WorkManager、不发通知，
 * 因此可以脱离 Android 完整单测。节假日沿用工程既有约定（见 TradingCalendar）：
 * 周末不算交易日，法定节假日由「当天没有新行情」自然降级，不做交易日历表。
 */
@Suppress("TooManyFunctions") // 时间口径的纯函数集合（下一触发点/窗口/文本），拆开只会让调用点绕远
object TailSchedule {
    private val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    private const val DEFAULT_SCAN = "14:30"
    private const val DEFAULT_EXIT_START = "09:30"
    private const val DEFAULT_EXIT_END = "10:00"
    private const val SCAN_END = "15:00"

    /** 严格晚于 [nowMs] 的下一个扫描时刻：今天还没到就今天，否则顺延到下一个工作日。 */
    fun nextScanAt(nowMs: Long, scanText: String = DEFAULT_SCAN): Long {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), ZONE)
        val target = timeOf(scanText)
        val todayAt = now.toLocalDate().atTime(target).atZone(ZONE)
        if (isTradingDay(now.toLocalDate()) && todayAt.toInstant().toEpochMilli() > nowMs) {
            return todayAt.toInstant().toEpochMilli()
        }
        val nextDate = nextTradingDay(now.toLocalDate().plusDays(1))
        return nextDate.atTime(target).atZone(ZONE).toInstant().toEpochMilli()
    }

    /** 严格晚于 [nowMs] 的下一个处置时刻（默认次日 09:30）。 */
    fun nextExitAt(nowMs: Long, startText: String = DEFAULT_EXIT_START): Long {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), ZONE)
        val target = timeOf(startText)
        val todayAt = now.toLocalDate().atTime(target).atZone(ZONE)
        if (isTradingDay(now.toLocalDate()) && todayAt.toInstant().toEpochMilli() > nowMs) {
            return todayAt.toInstant().toEpochMilli()
        }
        val nextDate = nextTradingDay(now.toLocalDate().plusDays(1))
        return nextDate.atTime(target).atZone(ZONE).toInstant().toEpochMilli()
    }

    /** 当前是否落在扫描窗口（默认 14:30~15:00）：冷启动补跑用，不用于排程。 */
    fun inScanWindow(nowMs: Long, scanText: String = DEFAULT_SCAN): Boolean =
        inWindow(nowMs, scanText, SCAN_END)

    /** 当前是否落在处置窗口（默认 09:30~10:00）。 */
    fun inExitWindow(
        nowMs: Long,
        startText: String = DEFAULT_EXIT_START,
        endText: String = DEFAULT_EXIT_END,
    ): Boolean = inWindow(nowMs, startText, endText)

    /** 距离下一次扫描还有多少毫秒，界面「下次 14:30」直接用。 */
    fun untilScanMs(nowMs: Long, scanText: String = DEFAULT_SCAN): Long =
        (nextScanAt(nowMs, scanText) - nowMs).coerceAtLeast(0L)

    fun scanClockText(nowMs: Long, scanText: String = DEFAULT_SCAN): String =
        "次一交易日 ${normalize(scanText)}"

    fun exitClockText(nowMs: Long, startText: String = DEFAULT_EXIT_START): String =
        "次一交易日 ${normalize(startText)}~${DEFAULT_EXIT_END}"

    fun isTradingDay(date: LocalDate): Boolean =
        date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY

    /** 从 [date] 起找到第一个交易日（含当天）。 */
    fun nextTradingDay(date: LocalDate): LocalDate {
        var cursor = date
        while (!isTradingDay(cursor)) cursor = cursor.plusDays(1)
        return cursor
    }

    /** 本地日期时间 → 毫秒，测试与界面展示共用。 */
    fun epochOf(date: LocalDate, clock: String): Long =
        date.atTime(timeOf(clock)).atZone(ZONE).toInstant().toEpochMilli()

    fun localText(epochMs: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZONE)

    private fun inWindow(nowMs: Long, startText: String, endText: String): Boolean {
        val now = localText(nowMs)
        if (!isTradingDay(now.toLocalDate())) return false
        val time = now.toLocalTime()
        return !time.isBefore(timeOf(startText)) && !time.isAfter(timeOf(endText))
    }

    /** `14:30` / `1430` / `14：30` 都能吃；非法回落到 14:30。 */
    private fun timeOf(text: String): LocalTime {
        val cleaned = text.trim().replace("：", ":")
        val parts = cleaned.split(":")
        val hour: Int
        val minute: Int
        if (parts.size == 1 && cleaned.length in COMPACT_MIN_LEN..COMPACT_MAX_LEN) {
            // 手输的「1435」形态：前两位小时、后两位分钟
            val digits = cleaned.padStart(CLOCK_DIGITS, '0')
            hour = digits.take(2).toIntOrNull() ?: return DEFAULT_TIME
            minute = digits.takeLast(2).toIntOrNull() ?: return DEFAULT_TIME
        } else {
            hour = parts.getOrNull(0)?.toIntOrNull() ?: return DEFAULT_TIME
            minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        }
        if (hour !in 0..HOUR_MAX || minute !in 0..MINUTE_MAX) return DEFAULT_TIME
        return LocalTime.of(hour, minute)
    }

    private fun normalize(text: String): String {
        val time = timeOf(text)
        return String.format(java.util.Locale.CHINA, "%02d:%02d", time.hour, time.minute)
    }

    private const val COMPACT_MIN_LEN = 3
    private const val COMPACT_MAX_LEN = 4
    private const val CLOCK_DIGITS = 4
    private const val HOUR_MAX = 23
    private const val MINUTE_MAX = 59
    private const val DEFAULT_SCAN_HOUR = 14
    private const val DEFAULT_SCAN_MINUTE = 30
    private val DEFAULT_TIME: LocalTime = LocalTime.of(DEFAULT_SCAN_HOUR, DEFAULT_SCAN_MINUTE)
}
