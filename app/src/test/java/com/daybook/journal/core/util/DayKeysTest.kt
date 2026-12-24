package com.daybook.journal.core.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class DayKeysTest {

    @Test
    fun `formats the date short date month and time in Chinese and English`() {
        val day = 20261014
        val millis = millisOf(2026, 10, 14, 21, 3)
        val chinese = Locale.SIMPLIFIED_CHINESE
        val english = Locale.US
        assertThat(DayKeys.formatDate(day, chinese)).isEqualTo("2026年10月14日")
        assertThat(DayKeys.formatShort(day, chinese)).isEqualTo("10月14日 周三")
        assertThat(DayKeys.formatYearMonth(day, chinese)).isEqualTo("2026年10月")
        assertThat(DayKeys.formatTime(millis, zone, chinese)).isEqualTo("21:03")
        assertThat(DayKeys.formatDate(day, english)).isEqualTo("Oct 14, 2026")
        assertThat(DayKeys.formatShort(day, english)).isEqualTo("Oct 14 · Wed")
        assertThat(DayKeys.formatYearMonth(day, english)).isEqualTo("October 2026")
        assertThat(DayKeys.formatTime(millis, zone, english)).isEqualTo("9:03 PM")
    }

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun millisOf(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun `epoch millis becomes yyyyMMdd in local zone`() {
        val millis = millisOf(2026, 10, 14, 21, 3)
        assertThat(DayKeys.of(millis, zone)).isEqualTo(20261014)
    }

    @Test
    fun `late night belongs to that local day, not the next UTC day`() {
        // 北京时间 23:40 = UTC 15:40，同一天；不能因为 UTC 而算到次日
        val millis = millisOf(2026, 10, 14, 23, 40)
        assertThat(DayKeys.of(millis, zone)).isEqualTo(20261014)
    }

    @Test
    fun `early morning belongs to that local day even though UTC is previous day`() {
        // 北京时间 00:20 = UTC 前一日 16:20
        val millis = millisOf(2026, 10, 14, 0, 20)
        assertThat(DayKeys.of(millis, zone)).isEqualTo(20261014)
    }

    @Test
    fun `dayKey round trips back to the same local date`() {
        val dayKey = 20260228
        assertThat(DayKeys.toLocalDate(dayKey)).isEqualTo(LocalDate.of(2026, 2, 28))
    }

    @Test
    fun `single digit month and day keep their padding`() {
        val millis = millisOf(2026, 3, 7, 12, 0)
        assertThat(DayKeys.of(millis, zone)).isEqualTo(20260307)
        assertThat(DayKeys.toLocalDate(20260307)).isEqualTo(LocalDate.of(2026, 3, 7))
    }

    @Test
    fun `first and last day of month are computed correctly`() {
        assertThat(DayKeys.firstDayOfMonth(20261014)).isEqualTo(20261001)
        assertThat(DayKeys.lastDayOfMonth(20261014)).isEqualTo(20261031)
        // 二月与闰年
        assertThat(DayKeys.lastDayOfMonth(20260210)).isEqualTo(20260228)
        assertThat(DayKeys.lastDayOfMonth(20240210)).isEqualTo(20240229)
    }

    @Test
    fun `adding months lands on the same day when it exists`() {
        assertThat(DayKeys.plusMonths(20261014, -1)).isEqualTo(20260914)
        assertThat(DayKeys.plusMonths(20261014, 1)).isEqualTo(20261114)
        assertThat(DayKeys.plusMonths(20260131, 1)).isEqualTo(20260228)
    }

    @Test
    fun `adding days crosses month and year boundaries`() {
        assertThat(DayKeys.plusDays(20261231, 1)).isEqualTo(20270101)
        assertThat(DayKeys.plusDays(20261101, -1)).isEqualTo(20261031)
    }

    @Test
    fun `start and end of day bracket the whole local day`() {
        val start = DayKeys.startOfDayMillis(20261014, zone)
        val end = DayKeys.endOfDayMillis(20261014, zone)
        assertThat(end - start).isEqualTo(24 * 60 * 60 * 1000L - 1)
        assertThat(DayKeys.of(start, zone)).isEqualTo(20261014)
        assertThat(DayKeys.of(end, zone)).isEqualTo(20261014)
    }
}
