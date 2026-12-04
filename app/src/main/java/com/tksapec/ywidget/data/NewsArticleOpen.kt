package com.tksapec.ywidget.data

import kotlinx.coroutines.CancellationException

internal enum class NewsArticleOpenResult { Rejected, LaunchFailed, Opened, OpenedHistorySaved, OpenedHistorySaveFailed }

internal suspend fun openNewsArticleAndRecordRead(
    url: String,
    historyEnabled: Boolean,
    launch: suspend (String) -> Boolean,
    saveRead: suspend (String) -> Boolean,
    redraw: suspend () -> Unit,
): NewsArticleOpenResult {
    if (!isAllowedExternalUrl(url)) return NewsArticleOpenResult.Rejected
    val opened = try {
        launch(url)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
    if (!opened) return NewsArticleOpenResult.LaunchFailed
    if (!historyEnabled) return NewsArticleOpenResult.Opened
    val saved = try {
        saveRead(url)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
    if (!saved) return NewsArticleOpenResult.OpenedHistorySaveFailed
    try {
        redraw()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        // Opening the external article remains successful if widget rendering fails.
    }
    return NewsArticleOpenResult.OpenedHistorySaved
}
