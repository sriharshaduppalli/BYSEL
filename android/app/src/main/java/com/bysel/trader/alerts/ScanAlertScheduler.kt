package com.bysel.trader.alerts

import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Schedules the post-close scan-alert pass for ~16:05 IST on trading days.
 *
 * Cash/F&O settle by 15:40 IST under CAS; a short buffer lets EOD snapshots
 * land before we re-run the learner's saved screens.
 */
object ScanAlertScheduler {
    private val IST: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")
    const val TARGET_HOUR = 16
    const val TARGET_MINUTE = 5
    const val UNIQUE_WORK_NAME = "bysel_scan_alerts_daily"
    const val WORK_TAG = "bysel_scan_alerts"

    /** Milliseconds until the next weekday 16:05 IST (at least [minDelayMs]). */
    fun delayUntilNextRunMs(
        nowMs: Long = System.currentTimeMillis(),
        minDelayMs: Long = TimeUnit.MINUTES.toMillis(1),
    ): Long {
        val target = nextRunCalendar(nowMs)
        val delay = target.timeInMillis - nowMs
        return delay.coerceAtLeast(minDelayMs)
    }

    /** IST calendar for the next eligible run. */
    fun nextRunCalendar(nowMs: Long = System.currentTimeMillis()): Calendar {
        val now = Calendar.getInstance(IST).apply { timeInMillis = nowMs }
        val candidate = Calendar.getInstance(IST).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, TARGET_HOUR)
            set(Calendar.MINUTE, TARGET_MINUTE)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (!candidate.after(now)) {
            candidate.add(Calendar.DAY_OF_MONTH, 1)
        }
        while (isWeekend(candidate)) {
            candidate.add(Calendar.DAY_OF_MONTH, 1)
        }
        return candidate
    }

    fun istDateKey(nowMs: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance(IST).apply { timeInMillis = nowMs }
        val y = c.get(Calendar.YEAR)
        val m = c.get(Calendar.MONTH) + 1
        val d = c.get(Calendar.DAY_OF_MONTH)
        return "%04d-%02d-%02d".format(y, m, d)
    }

    fun isWeekend(nowMs: Long = System.currentTimeMillis()): Boolean {
        val c = Calendar.getInstance(IST).apply { timeInMillis = nowMs }
        return isWeekend(c)
    }

    fun isPastTargetToday(nowMs: Long = System.currentTimeMillis()): Boolean {
        val c = Calendar.getInstance(IST).apply { timeInMillis = nowMs }
        val mins = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return mins >= TARGET_HOUR * 60 + TARGET_MINUTE
    }

    private fun isWeekend(c: Calendar): Boolean {
        val dow = c.get(Calendar.DAY_OF_WEEK)
        return dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
    }
}
