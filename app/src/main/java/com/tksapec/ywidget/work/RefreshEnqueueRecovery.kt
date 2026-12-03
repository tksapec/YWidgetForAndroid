package com.tksapec.ywidget.work

import kotlinx.coroutines.CancellationException

internal suspend fun <T> enqueueRefreshWithRecovery(
    replaceExistingWork: Boolean,
    restoreQueuedState: suspend () -> Unit,
    enqueue: suspend () -> T,
): T {
    try {
        return enqueue()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        if (replaceExistingWork) restoreQueuedState()
        throw error
    }
}
