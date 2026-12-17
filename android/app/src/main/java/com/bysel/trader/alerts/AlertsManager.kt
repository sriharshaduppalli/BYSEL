package com.bysel.trader.alerts
import com.bysel.trader.ui.format.usFmt

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.bysel.trader.MainActivity
import com.bysel.trader.R
import com.bysel.trader.data.models.Alert
import com.bysel.trader.navigation.ShortcutActions
import java.util.concurrent.TimeUnit

private const val CHANNEL_PRICE_ALERTS = "bysel_price_alerts"
private const val CHANNEL_SCAN_ALERTS = "bysel_scan_alerts"
private const val CHANNEL_PRACTICE = "bysel_practice"
private const val CHANNEL_LEGACY = "bysel_alerts"
private const val GROUP_PRICE_ALERTS = "bysel_price_alerts_group"
private const val GROUP_SCAN_ALERTS = "bysel_scan_alerts_group"
private const val NOTIF_ID_BASE = 10_000
private const val SCAN_NOTIF_ID_BASE = 12_000
private const val TEST_NOTIF_ID = 19_999
private const val PRICE_SUMMARY_ID = 19_998
private const val SCAN_SUMMARY_ID = 19_997
const val PREFS_ALERTS = "bysel_settings"
const val PREF_PRICE_ALERT_NOTIFICATIONS = "price_alert_notifications_enabled"
const val PREF_SCAN_ALERT_NOTIFICATIONS = "scan_alert_notifications_enabled"
const val PREF_LAST_SCAN_ALERT_DAY = "last_scan_alert_day"

class AlertsManager(private val context: Context) {

    private val nmCompat = NotificationManagerCompat.from(context)
    private val prefs = context.getSharedPreferences(PREFS_ALERTS, Context.MODE_PRIVATE)
    private val accentColor: Int by lazy {
        ContextCompat.getColor(context, R.color.notification_accent)
    }

    init {
        createChannelsIfNeeded()
        scheduleBackgroundAlertWorker()
        scheduleScanAlertWorker()
    }

    private fun createChannelsIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PRICE_ALERTS,
                "Price alerts",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Triggered when a watched stock crosses your price level"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SCAN_ALERTS,
                "Scan alerts",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "After market close when a saved custom screen still has matches"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PRACTICE,
                "Practice & system",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Test notifications and practice reminders"
            },
        )
        // Keep legacy channel for users who already customized it.
        if (nm.getNotificationChannel(CHANNEL_LEGACY) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_LEGACY,
                    "BYSEL Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    fun arePriceAlertNotificationsEnabled(): Boolean =
        prefs.getBoolean(PREF_PRICE_ALERT_NOTIFICATIONS, true)

    fun setPriceAlertNotificationsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_PRICE_ALERT_NOTIFICATIONS, enabled).apply()
    }

    fun areScanAlertNotificationsEnabled(): Boolean =
        prefs.getBoolean(PREF_SCAN_ALERT_NOTIFICATIONS, true)

    fun setScanAlertNotificationsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SCAN_ALERT_NOTIFICATIONS, enabled).apply()
        if (enabled) scheduleScanAlertWorker(force = true)
    }

    fun lastScanAlertDay(): String? = prefs.getString(PREF_LAST_SCAN_ALERT_DAY, null)

    fun markScanAlertDay(dayKey: String) {
        prefs.edit().putString(PREF_LAST_SCAN_ALERT_DAY, dayKey).apply()
    }

    fun hasPostNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun areSystemNotificationsEnabled(): Boolean = nmCompat.areNotificationsEnabled()

    fun canDeliverNotifications(): Boolean =
        arePriceAlertNotificationsEnabled() &&
            hasPostNotificationPermission() &&
            areSystemNotificationsEnabled()

    fun canDeliverScanAlerts(): Boolean =
        areScanAlertNotificationsEnabled() &&
            hasPostNotificationPermission() &&
            areSystemNotificationsEnabled()

    fun notificationStatusLabel(): String = when {
        !hasPostNotificationPermission() -> "Permission needed to show alerts"
        !areSystemNotificationsEnabled() -> "Notifications blocked in system settings"
        !arePriceAlertNotificationsEnabled() && !areScanAlertNotificationsEnabled() ->
            "Price and scan alert banners are off"
        !arePriceAlertNotificationsEnabled() -> "Price alerts off · scan alerts on"
        !areScanAlertNotificationsEnabled() -> "Price alerts on · scan alerts off"
        else -> "Price and scan alerts can notify on this device"
    }

    fun sendPriceAlert(alert: Alert, price: Double, detail: String? = null) {
        if (!canDeliverNotifications()) return

        val symbol = alert.symbol.trim().uppercase()
        val threshold = usFmt("%.2f", alert.thresholdPrice)
        val now = usFmt("%.2f", price)
        // Title = most important scan line (≤30 chars); keep app name out of the title.
        val title = symbol.take(30)
        val body = detail ?: when (alert.alertType.uppercase()) {
            "ABOVE" -> "Crossed above ₹$threshold · now ₹$now"
            "BELOW" -> "Dropped below ₹$threshold · now ₹$now"
            else -> "Alert level hit · now ₹$now"
        }
        notify(
            id = NOTIF_ID_BASE + (alert.id and 0x0FFF),
            title = title,
            body = body,
            channelId = CHANNEL_PRICE_ALERTS,
            shortcutAction = ShortcutActions.PRICE_ALERTS,
            symbol = symbol,
            category = NotificationCompat.CATEGORY_STATUS,
            groupKey = GROUP_PRICE_ALERTS,
            postGroupSummary = true,
        )
    }

    /** Used from Settings so users can verify permission + channel wiring. */
    fun sendTestNotification(): Boolean {
        if (!hasPostNotificationPermission() || !areSystemNotificationsEnabled()) return false
        notify(
            id = TEST_NOTIF_ID,
            title = "Notifications work",
            body = "You’ll get a similar banner when a price or scan alert triggers.",
            channelId = CHANNEL_PRACTICE,
            shortcutAction = ShortcutActions.PRICE_ALERTS,
            symbol = null,
            category = NotificationCompat.CATEGORY_STATUS,
            groupKey = null,
            postGroupSummary = false,
        )
        return true
    }

    /**
     * Post-close match for a saved custom screen. Title stays short; body lists
     * a few symbols so the learner can open Scanner without guessing.
     */
    fun sendScanAlert(
        screenId: Int,
        screenName: String,
        matched: Int,
        symbols: List<String>,
    ) {
        if (!canDeliverScanAlerts()) return
        val title = screenName.trim().ifBlank { "Saved screen" }.take(30)
        val sample = symbols.filter { it.isNotBlank() }.take(3).joinToString(", ")
        val body = when {
            sample.isNotBlank() && matched > symbols.size ->
                "$matched matches after close · $sample…"
            sample.isNotBlank() ->
                "$matched match${if (matched == 1) "" else "es"} after close · $sample"
            else ->
                "$matched name${if (matched == 1) "" else "s"} matched after market close"
        }
        notify(
            id = SCAN_NOTIF_ID_BASE + (screenId and 0x0FFF),
            title = title,
            body = body,
            channelId = CHANNEL_SCAN_ALERTS,
            shortcutAction = ShortcutActions.SCANNER,
            symbol = symbols.firstOrNull(),
            category = NotificationCompat.CATEGORY_STATUS,
            groupKey = GROUP_SCAN_ALERTS,
            postGroupSummary = true,
            summaryChannelId = CHANNEL_SCAN_ALERTS,
            summaryId = SCAN_SUMMARY_ID,
            summaryTitle = "Scan alerts",
            summaryText = "Saved screens matched after close",
        )
    }

    private fun notify(
        id: Int,
        title: String,
        body: String,
        channelId: String,
        shortcutAction: String,
        symbol: String?,
        category: String,
        groupKey: String?,
        postGroupSummary: Boolean,
        summaryChannelId: String = CHANNEL_PRICE_ALERTS,
        summaryId: Int = PRICE_SUMMARY_ID,
        summaryTitle: String = "Price alerts",
        summaryText: String = "Market level crossed",
    ) {
        val contentPending = activityPending(id, shortcutAction, symbol)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(accentColor)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentPending)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(category)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setShowWhen(true)

        if (!groupKey.isNullOrBlank()) {
            builder.setGroup(groupKey)
        }

        try {
            nmCompat.notify(id, builder.build())
            if (postGroupSummary && !groupKey.isNullOrBlank()) {
                postGroupSummary(
                    groupKey = groupKey,
                    channelId = summaryChannelId,
                    summaryId = summaryId,
                    title = summaryTitle,
                    text = summaryText,
                    shortcutAction = shortcutAction,
                )
            }
        } catch (_: SecurityException) {
            // Android 13+ without POST_NOTIFICATIONS
        }
    }

    private fun postGroupSummary(
        groupKey: String,
        channelId: String,
        summaryId: Int,
        title: String,
        text: String,
        shortcutAction: String,
    ) {
        val summary = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(accentColor)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(
                NotificationCompat.InboxStyle()
                    .setSummaryText(title),
            )
            .setContentIntent(
                activityPending(summaryId, shortcutAction, symbol = null),
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setGroup(groupKey)
            .setGroupSummary(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            nmCompat.notify(summaryId, summary)
        } catch (_: SecurityException) {
        }
    }

    private fun activityPending(
        requestCode: Int,
        shortcutAction: String,
        symbol: String?,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(ShortcutActions.EXTRA_ACTION, shortcutAction)
            if (!symbol.isNullOrBlank()) {
                putExtra(ShortcutActions.EXTRA_ALERT_SYMBOL, symbol.trim().uppercase())
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun scheduleBackgroundAlertWorker() {
        try {
            val work = PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
                .addTag("bysel_alerts_poll")
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("bysel_alerts_poll", ExistingPeriodicWorkPolicy.KEEP, work)
        } catch (_: Exception) {
        }
    }

    /**
     * One-shot WorkManager job aimed at ~16:05 IST; the worker re-enqueues the next day.
     * [delayOverrideMs] is used when the live session is still open and we need a nudge.
     */
    fun scheduleScanAlertWorker(force: Boolean = false, delayOverrideMs: Long? = null) {
        try {
            val delayMs = delayOverrideMs ?: ScanAlertScheduler.delayUntilNextRunMs()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val work = OneTimeWorkRequestBuilder<ScanAlertWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .addTag(ScanAlertScheduler.WORK_TAG)
                .build()
            val policy = if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
            WorkManager.getInstance(context)
                .enqueueUniqueWork(ScanAlertScheduler.UNIQUE_WORK_NAME, policy, work)
        } catch (_: Exception) {
        }
    }
}
