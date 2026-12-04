package com.tksapec.ywidget.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.tksapec.ywidget.data.WidgetPreferences
import kotlinx.coroutines.CancellationException

class RefreshTriggerWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val preferences = WidgetPreferences(applicationContext)
            RefreshWorker.reconcileQueuedState(applicationContext, preferences)
            if (RefreshWorker.enqueuePendingManualRequests(applicationContext)) return Result.success()
            val settings = preferences.currentSettings()
            if (!RefreshWorker.isRefreshDueForLiveWidgets(
                    context = applicationContext,
                    preferences = preferences,
                    settings = settings,
                    nowMillis = System.currentTimeMillis(),
                    scheduledTick = true,
                )) return Result.success()
            RefreshWorker.enqueueImmediateIfDueFromSettings(applicationContext)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
