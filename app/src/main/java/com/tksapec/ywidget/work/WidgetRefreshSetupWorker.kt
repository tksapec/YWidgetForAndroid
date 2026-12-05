package com.tksapec.ywidget.work

import android.content.Context
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.tksapec.ywidget.data.WidgetPreferences
import com.tksapec.ywidget.data.shouldClearWidgetStateAfterCancellation
import com.tksapec.ywidget.data.shouldTearDownWidgetWork
import com.tksapec.ywidget.widget.safeUpdateAll
import kotlinx.coroutines.CancellationException

class WidgetRefreshSetupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        return try {
            val placedWidgetCount = placedWidgetIds(context).size
            if (shouldTearDownWidgetWork(placedWidgetCount)) {
                RefreshWorker.cancelAll(context)
                RainAlertWorker.cancelAndAwait(context)
                // Placement broadcasts can arrive while WorkManager cancellation is awaited.
                // Re-read the platform's live IDs before clearing shared state.
                val remainingWidgetIds = placedWidgetIds(context)
                if (!shouldClearWidgetStateAfterCancellation(remainingWidgetIds.size)) {
                    reconcileForPlacedWidgets(context)
                    return Result.success()
                }
                val preferences = WidgetPreferences(context)
                preferences.pruneWidgetInstanceConfigs(remainingWidgetIds)
                preferences.clearRefreshState()
                safeUpdateAll(context)
                return Result.success()
            }

            // Broadcast inputs may have waited in the setup queue while a widget was re-added.
            // Current placement is authoritative; a stale disabled event must not clear its work.

            reconcileForPlacedWidgets(context)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Failed to configure widget refresh (${error.javaClass.simpleName})")
            safeUpdateAll(context)
            Result.retry()
        }
    }

    private suspend fun reconcileForPlacedWidgets(context: Context) {
        val preferences = WidgetPreferences(context)
        preferences.pruneWidgetInstanceConfigs(placedWidgetIds(context))
        RefreshWorker.reconcileQueuedState(context, preferences)
        val refreshSchedule = RefreshWorker.schedulePeriodicFromSettingsOutcome(context)
        if (refreshSchedule.status == WorkSchedulingStatus.Failed) error(refreshSchedule.userMessage())
        if (inputData.getBoolean(INPUT_REFRESH_IMMEDIATELY, false)) {
            RefreshWorker.enqueueImmediateByUser(context, includeRainAlert = false)
            val rainImmediate = RainAlertWorker.enqueueImmediateIfConfiguredOutcome(context)
            if (rainImmediate.status == WorkSchedulingStatus.Failed) error(rainImmediate.userMessage())
        } else {
            val rainSchedule = RainAlertWorker.scheduleFromSettingsOutcome(context)
            if (rainSchedule.status == WorkSchedulingStatus.Failed) error(rainSchedule.userMessage())
            RefreshWorker.enqueueImmediateIfDueFromSettings(context)
        }
        safeUpdateAll(context)
    }

    companion object {
        private const val TAG = "WidgetRefreshSetup"
        private const val UNIQUE_WORK = "ywidget_refresh_setup"
        private const val INPUT_REFRESH_IMMEDIATELY = "refresh_immediately"

        internal fun buildSetupInput(refreshImmediately: Boolean): Data =
            androidx.work.workDataOf(
                INPUT_REFRESH_IMMEDIATELY to refreshImmediately,
            )

        fun enqueue(context: Context, refreshImmediately: Boolean) {
            val request = OneTimeWorkRequestBuilder<WidgetRefreshSetupWorker>()
                .setInputData(buildSetupInput(refreshImmediately))
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}

fun shouldRunWidgetRefreshSetup(action: String?): Boolean = when (action) {
    "android.appwidget.action.APPWIDGET_ENABLED",
    "android.appwidget.action.APPWIDGET_UPDATE",
    android.content.Intent.ACTION_BOOT_COMPLETED,
    android.content.Intent.ACTION_MY_PACKAGE_REPLACED,
    android.content.Intent.ACTION_TIME_CHANGED,
    android.content.Intent.ACTION_TIMEZONE_CHANGED,
    -> true
    else -> false
}

private fun placedWidgetIds(context: Context): IntArray =
    AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, com.tksapec.ywidget.widget.YWidgetReceiver::class.java))
