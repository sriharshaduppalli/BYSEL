package com.bysel.trader.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class ScanAlertSchedulerTest {
    private val ist: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")

    private fun istMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        return Calendar.getInstance(ist).apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun weekdayMorningSchedulesSameDay() {
        // Tuesday 16 Dec 2025 10:00 IST → same day 16:05
        val now = istMillis(2025, Calendar.DECEMBER, 16, 10, 0)
        val next = ScanAlertScheduler.nextRunCalendar(now)
        assertEquals(2025, next.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, next.get(Calendar.MONTH))
        assertEquals(16, next.get(Calendar.DAY_OF_MONTH))
        assertEquals(16, next.get(Calendar.HOUR_OF_DAY))
        assertEquals(5, next.get(Calendar.MINUTE))
        val delay = ScanAlertScheduler.delayUntilNextRunMs(now, minDelayMs = 0)
        assertEquals(TimeUnit.HOURS.toMillis(6) + TimeUnit.MINUTES.toMillis(5), delay)
    }

    @Test
    fun afterTargetRollsToNextWeekday() {
        // Tuesday 16 Dec 2025 17:00 IST → Wednesday 17 Dec 16:05
        val now = istMillis(2025, Calendar.DECEMBER, 16, 17, 0)
        val next = ScanAlertScheduler.nextRunCalendar(now)
        assertEquals(17, next.get(Calendar.DAY_OF_MONTH))
        assertEquals(16, next.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun fridayEveningSkipsWeekend() {
        // Friday 19 Dec 2025 17:00 IST → Monday 22 Dec 16:05
        val now = istMillis(2025, Calendar.DECEMBER, 19, 17, 0)
        val next = ScanAlertScheduler.nextRunCalendar(now)
        assertEquals(Calendar.MONDAY, next.get(Calendar.DAY_OF_WEEK))
        assertEquals(22, next.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun weekendFlagAndDateKey() {
        assertTrue(ScanAlertScheduler.isWeekend(istMillis(2025, Calendar.DECEMBER, 20, 12, 0)))
        assertFalse(ScanAlertScheduler.isWeekend(istMillis(2025, Calendar.DECEMBER, 16, 12, 0)))
        assertEquals("2025-12-16", ScanAlertScheduler.istDateKey(istMillis(2025, Calendar.DECEMBER, 16, 9, 15)))
        assertTrue(ScanAlertScheduler.isPastTargetToday(istMillis(2025, Calendar.DECEMBER, 16, 16, 5)))
        assertFalse(ScanAlertScheduler.isPastTargetToday(istMillis(2025, Calendar.DECEMBER, 16, 16, 4)))
    }
}
