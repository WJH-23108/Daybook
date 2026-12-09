package com.daybook.journal.core.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 本地日期键：`yyyyMMdd`（如 20261014）。
 *
 * 用 Int 存进数据库，日历打点、按月范围查询都只是一个 BETWEEN，不用处理时区字符串。
 */
object DayKeys {

    fun of(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Int =
        of0(toLocalDate(epochMillis, zone))

    /** 直接按月历格子构造 dayKey。 */
    fun of(year: Int, month: Int, day: Int): Int = year * 10000 + month * 100 + day

    fun toLocalDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    fun toLocalDate(dayKey: Int): LocalDate =
        LocalDate.of(dayKey / 10000, dayKey / 100 % 100, dayKey % 100)

    /** 该天 00:00:00 的 epoch millis。 */
    fun startOfDayMillis(dayKey: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
        toLocalDate(dayKey).atStartOfDay(zone).toInstant().toEpochMilli()

    /** 该天 23:59:59.999 的 epoch millis。 */
    fun endOfDayMillis(dayKey: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
        toLocalDate(dayKey).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1

    fun plusDays(dayKey: Int, days: Long): Int = of0(toLocalDate(dayKey).plusDays(days))

    fun plusMonths(dayKey: Int, months: Long): Int = of0(toLocalDate(dayKey).plusMonths(months))

    fun firstDayOfMonth(dayKey: Int): Int = of0(toLocalDate(dayKey).withDayOfMonth(1))

    fun lastDayOfMonth(dayKey: Int): Int {
        val date = toLocalDate(dayKey)
        return of0(date.withDayOfMonth(date.lengthOfMonth()))
    }

    /** 显示用：`2026年10月14日`。 */
    fun formatDate(dayKey: Int, locale: Locale = Locale.SIMPLIFIED_CHINESE): String =
        DATE_FORMATTER.withLocale(locale).format(toLocalDate(dayKey))

    /** 显示用：`10月14日 周三`。 */
    fun formatShort(dayKey: Int, locale: Locale = Locale.SIMPLIFIED_CHINESE): String =
        SHORT_FORMATTER.withLocale(locale).format(toLocalDate(dayKey))

    /** epoch millis → `HH:mm`。 */
    fun formatTime(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TIME_FORMATTER.withLocale(Locale.SIMPLIFIED_CHINESE)
            .format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    private fun of0(date: LocalDate): Int = date.year * 10000 + date.monthValue * 100 + date.dayOfMonth

    private val DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy年M月d日")
    private val SHORT_FORMATTER = DateTimeFormatter.ofPattern("M月d日 EEE")
    private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")
}
