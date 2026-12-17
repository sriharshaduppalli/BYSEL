package com.bysel.trader.alerts

import org.junit.Assert
import org.junit.Test

class AlertWorkerTest {
    @Test
    fun scanAlertSchedulerConstantsAreStable() {
        // Detailed worker tests need WorkManager instrumentation; keep a light
        // compile-time anchor for the scan-alert unique work name.
        Assert.assertEquals("bysel_scan_alerts_daily", ScanAlertScheduler.UNIQUE_WORK_NAME)
        Assert.assertEquals(16, ScanAlertScheduler.TARGET_HOUR)
        Assert.assertEquals(5, ScanAlertScheduler.TARGET_MINUTE)
    }
}
