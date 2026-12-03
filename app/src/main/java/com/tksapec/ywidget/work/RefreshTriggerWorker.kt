package com.tksapec.ywidget.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.tksapec.ywidget.data.WidgetPreferences
import com.tksapec.ywidget.data.isRefreshDue
import kotlinx.coroutines.CancellationException

class RefreshTriggerWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val preferences = WidgetPreferences(applicationContext)
            RefreshWorker.reconcileQueuedState(applicationContext, preferences)
            val settings = preferences.currentSettings()
            if (!settings.isRefreshDue(System.currentTimeMillis(), scheduledTick = true)) return Result.success()
            RefreshWorker.enqueueImmediateIfDueFromSettings(applicationContext)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
