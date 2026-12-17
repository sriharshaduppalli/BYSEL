package com.bysel.trader.alerts

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class AlertsManagerTest {

    @Test
    fun sendPriceAlert_doesNotThrow() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val mgr = AlertsManager(ctx)
        val alert = com.bysel.trader.data.models.Alert(id = 123, symbol = "TEST", thresholdPrice = 100.0, alertType = "ABOVE")
        // Should not throw when sending a notification (Robolectric provides a shadowed NotificationManager)
        mgr.sendPriceAlert(alert, 123.45)
        Assert.assertTrue(true)
    }

    @Test
    fun sendScanAlert_andPrefs_doNotThrow() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val mgr = AlertsManager(ctx)
        Assert.assertTrue(mgr.areScanAlertNotificationsEnabled())
        mgr.setScanAlertNotificationsEnabled(false)
        Assert.assertFalse(mgr.areScanAlertNotificationsEnabled())
        mgr.setScanAlertNotificationsEnabled(true)
        mgr.markScanAlertDay("2025-12-16")
        Assert.assertEquals("2025-12-16", mgr.lastScanAlertDay())
        mgr.sendScanAlert(
            screenId = 7,
            screenName = "Quality compounders",
            matched = 4,
            symbols = listOf("INFY", "TCS", "HCLTECH"),
        )
    }
}
