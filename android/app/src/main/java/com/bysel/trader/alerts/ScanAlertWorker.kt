package com.bysel.trader.alerts

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.bysel.trader.data.auth.AuthSessionManager
import com.bysel.trader.data.local.BYSELDatabase
import com.bysel.trader.data.repository.Result as RepoResult
import com.bysel.trader.data.repository.TradingRepository
import com.bysel.trader.utils.MarketSession
import java.util.concurrent.TimeUnit

private const val TAG = "BYSEL-ScanAlert"

/**
 * After the cash/F&O session closes, re-runs each saved custom screen and posts
 * a local notification when any names still match.
 */
class ScanAlertWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val alertsManager = AlertsManager(applicationContext)
        return try {
            if (!alertsManager.areScanAlertNotificationsEnabled()) {
                alertsManager.scheduleScanAlertWorker(force = true)
                return Result.success()
            }
            if (!AuthSessionManager.hasSession()) {
                Log.i(TAG, "No signed-in session — skipping scan alert pass")
                alertsManager.scheduleScanAlertWorker(force = true)
                return Result.success()
            }
            if (ScanAlertScheduler.isWeekend()) {
                alertsManager.scheduleScanAlertWorker(force = true)
                return Result.success()
            }
            // Still in the live window — nudge forward until after close.
            if (MarketSession.isOpen()) {
                alertsManager.scheduleScanAlertWorker(
                    force = true,
                    delayOverrideMs = TimeUnit.MINUTES.toMillis(20),
                )
                return Result.success()
            }
            if (!ScanAlertScheduler.isPastTargetToday()) {
                alertsManager.scheduleScanAlertWorker(force = true)
                return Result.success()
            }

            val todayKey = ScanAlertScheduler.istDateKey()
            if (alertsManager.lastScanAlertDay() == todayKey) {
                alertsManager.scheduleScanAlertWorker(force = true)
                return Result.success()
            }

            val db = BYSELDatabase.getInstance(applicationContext)
            val repo = TradingRepository(db)
            when (val screensResult = repo.getSavedScreens()) {
                is RepoResult.Error -> {
                    Log.w(TAG, "Saved screens unavailable: ${screensResult.message}")
                    return Result.retry()
                }
                is RepoResult.Loading -> return Result.retry()
                is RepoResult.Success -> {
                    val screens = screensResult.data
                    if (screens.isEmpty()) {
                        alertsManager.markScanAlertDay(todayKey)
                        alertsManager.scheduleScanAlertWorker(force = true)
                        return Result.success()
                    }
                    var notified = 0
                    for (screen in screens) {
                        val def = screen.definition.copy(
                            name = screen.name.ifBlank { screen.definition.name },
                            limit = 10,
                        )
                        when (val run = repo.runCustomScreen(def)) {
                            is RepoResult.Success -> {
                                val matched = run.data.matched
                                if (matched > 0) {
                                    val symbols = run.data.rows
                                        .map { it.symbol.trim().uppercase() }
                                        .filter { it.isNotBlank() }
                                        .take(4)
                                    alertsManager.sendScanAlert(
                                        screenId = screen.id,
                                        screenName = screen.name.ifBlank { "Saved screen" },
                                        matched = matched,
                                        symbols = symbols,
                                    )
                                    notified++
                                }
                            }
                            is RepoResult.Error -> Log.w(TAG, "Screen ${screen.id} failed: ${run.message}")
                            is RepoResult.Loading -> Unit
                        }
                    }
                    alertsManager.markScanAlertDay(todayKey)
                    Log.i(TAG, "Scan alert pass done — notified=$notified of ${screens.size}")
                }
            }
            alertsManager.scheduleScanAlertWorker(force = true)
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Scan alert pass failed", e)
            try {
                alertsManager.scheduleScanAlertWorker(force = true)
            } catch (_: Exception) {
            }
            Result.retry()
        }
    }
}
