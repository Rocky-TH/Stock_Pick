package com.stockpick.data.market.intraday

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 交易时段判断：只用来决定「分时数据要不要重新抓」，不做节假日日历。
 *
 * 节假日会表现为「当天没有分时」，抓一次拿不到新数据就沿用库里的上一交易日，
 * 不会反复报错；真正需要精度时再引入交易所日历。
 */
object TradingCalendar {
    private const val OPEN_HOUR = 9
    private const val OPEN_MINUTE = 15
    private const val CLOSE_HOUR = 15
    private const val CLOSE_MINUTE = 5
    private val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    private val OPEN: LocalTime = LocalTime.of(OPEN_HOUR, OPEN_MINUTE)
    private val CLOSE: LocalTime = LocalTime.of(CLOSE_HOUR, CLOSE_MINUTE)

    /** 周末之外都当交易日（节假日由「抓不到新数据」自然降级）。 */
    fun isTradingDay(date: LocalDate): Boolean =
        date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY

    /** 当前是否在连续竞价时段（含集合竞价与收盘后的几分钟缓冲）。 */
    fun isOpen(at: LocalDateTime): Boolean {
        if (!isTradingDay(at.toLocalDate())) return false
        val time = at.toLocalTime()
        return !time.isBefore(OPEN) && !time.isAfter(CLOSE)
    }

    fun localNow(epochMillis: Long): LocalDateTime =
        Instant.ofEpochMilli(epochMillis).atZone(ZONE).toLocalDateTime()

    fun isOpen(epochMillis: Long): Boolean = isOpen(localNow(epochMillis))

    /**
     * 当前应该看到的「最近一个交易日」：
     * 交易日 09:15 之后算当天，否则往前退到最近的工作日。
     */
    fun latestTradingDate(epochMillis: Long): LocalDate {
        val now = localNow(epochMillis)
        var date = now.toLocalDate()
        if (!isTradingDay(date) || (date == now.toLocalDate() && now.toLocalTime().isBefore(OPEN))) {
            date = date.minusDays(1)
        }
        while (!isTradingDay(date)) date = date.minusDays(1)
        return date
    }

    fun dateText(epochMillis: Long): String = latestTradingDate(epochMillis).toString()
}