package com.daybook.journal.core.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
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

    fun formatDate(dayKey: Int, locale: Locale = Locale.getDefault()): String =
        (if (locale.language == "zh") CHINESE_DATE else LOCAL_DATE)
            .withLocale(locale).format(toLocalDate(dayKey))

    fun formatShort(dayKey: Int, locale: Locale = Locale.getDefault()): String =
        when (locale.language) {
            "zh" -> CHINESE_SHORT
            "en" -> if (locale.country in listOf("", "US", "CA")) ENGLISH_SHORT else LOCAL_SHORT
            else -> LOCAL_SHORT
        }.withLocale(locale).format(toLocalDate(dayKey))

    fun formatYearMonth(dayKey: Int, locale: Locale = Locale.getDefault()): String =
        (if (locale.language == "zh") CHINESE_MONTH else LOCAL_MONTH)
            .withLocale(locale).format(toLocalDate(dayKey))

    fun formatTime(
        epochMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = (if (locale.language == "zh") CHINESE_TIME else LOCAL_TIME)
        .withLocale(locale).format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    private fun of0(date: LocalDate): Int = date.year * 10000 + date.monthValue * 100 + date.dayOfMonth

    private val CHINESE_DATE = DateTimeFormatter.ofPattern("yyyy年M月d日")
    private val CHINESE_SHORT = DateTimeFormatter.ofPattern("M月d日 EEE")
    private val CHINESE_MONTH = DateTimeFormatter.ofPattern("yyyy年M月")
    private val CHINESE_TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val LOCAL_DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    private val ENGLISH_SHORT = DateTimeFormatter.ofPattern("MMM d · EEE")
    private val LOCAL_SHORT = DateTimeFormatter.ofPattern("d MMM · EEE")
    private val LOCAL_MONTH = DateTimeFormatter.ofPattern("LLLL yyyy")
    private val LOCAL_TIME = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
}
