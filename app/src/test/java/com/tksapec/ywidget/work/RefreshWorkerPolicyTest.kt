package com.tksapec.ywidget.work

import androidx.work.ExistingWorkPolicy
import androidx.work.Data
import com.tksapec.ywidget.data.NewsItem
import com.tksapec.ywidget.data.REFRESH_ACTIVE_TIMEOUT_MILLIS
import com.tksapec.ywidget.data.RefreshResult
import com.tksapec.ywidget.data.WidgetSettings
import com.tksapec.ywidget.data.isRefreshDue
import com.tksapec.ywidget.work.shouldRunWidgetRefreshSetup
import com.tksapec.ywidget.network.EmptyRssException
import com.tksapec.ywidget.network.RssHttpException
import com.tksapec.ywidget.network.RssParseException
import com.tksapec.ywidget.network.WeatherHttpException
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshWorkerPolicyTest {
    @Test
    fun sixtyFourManualRainScopesStayWithinWorkManagerDataLimit() {
        val ids = (0 until 64).map { "00000000-0000-0000-0000-${it.toString().padStart(12, '0')}" }.toTypedArray()
        val scopes = (1..64).map { id ->
            "$id|${"a".repeat(64)}|${Long.MAX_VALUE}"
        }.toTypedArray()
        val bytes = Data.Builder()
            .putStringArray("rain_request_scopes", scopes.map { it as String? }.toTypedArray())
            .putStringArray("rain_manual_request_ids", ids.map { it as String? }.toTypedArray())
            .build()
            .toByteArray()
        assertTrue(bytes.size < 10 * 1024)
    }

    @Test
    fun manualWeatherProgressCompletesOnlyDurableTerminalOwners() {
        assertEquals(
            setOf("widget:1:inc:1"),
            completedWeatherOwnersForManualProgress(
                terminalOwnerTokens = setOf("widget:1:inc:1", "widget:2:inc:1"),
                retryOwnerTokens = setOf("widget:2:inc:1"),
                cacheSaved = true,
            ),
        )
        assertTrue(completedWeatherOwnersForManualProgress(
            terminalOwnerTokens = setOf("widget:1:inc:1"), retryOwnerTokens = emptySet(), cacheSaved = false,
        ).isEmpty())
    }

    @Test
    fun receiverSetupRunsOnlyForWidgetAndLifecycleBroadcasts() {
        assertTrue(shouldRunWidgetRefreshSetup("android.appwidget.action.APPWIDGET_ENABLED"))
        assertTrue(shouldRunWidgetRefreshSetup(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE))
        assertTrue(shouldRunWidgetRefreshSetup(android.content.Intent.ACTION_BOOT_COMPLETED))
        assertTrue(shouldRunWidgetRefreshSetup(android.content.Intent.ACTION_MY_PACKAGE_REPLACED))
        assertTrue(shouldRunWidgetRefreshSetup(android.content.Intent.ACTION_TIME_CHANGED))
        assertTrue(shouldRunWidgetRefreshSetup(android.content.Intent.ACTION_TIMEZONE_CHANGED))
        assertFalse(shouldRunWidgetRefreshSetup(android.content.Intent.ACTION_MAIN))
        assertFalse(shouldRunWidgetRefreshSetup("unrelated.action"))
    }

    @Test
    fun refreshWorkStartSchedulesCleanupAfterRunningState() = runBlocking {
        val calls = mutableListOf<String>()

        val started = prepareRefreshWork(
            markRunning = { calls += "running"; true },
            enqueueCleanup = { calls += "cleanup" },
            shouldUpdateWidget = { true },
            updateWidget = { calls += "widget" },
        )

        assertTrue(started)
        assertEquals(listOf("running", "cleanup", "widget"), calls)
    }

    @Test
    fun refreshOwnershipIsRecordedBeforeCleanupEnqueueCanFail() = runBlocking {
        val calls = mutableListOf<String>()
        try {
            prepareRefreshWork(
                markRunning = { true },
                onOwnershipAcquired = { calls += "owned" },
                enqueueCleanup = { error("enqueue failed") },
                shouldUpdateWidget = { false },
                updateWidget = {},
            )
        } catch (_: IllegalStateException) {
            calls += "failed"
        }
        assertEquals(listOf("owned", "failed"), calls)
    }

    @Test
    fun refreshWorkStartStopsWhenGenerationOwnershipWasLost() = runBlocking {
        val calls = mutableListOf<String>()

        val started = prepareRefreshWork(
            markRunning = { calls += "running"; false },
            enqueueCleanup = { calls += "cleanup" },
            shouldUpdateWidget = { true },
            updateWidget = { calls += "widget" },
        )

        assertFalse(started)
        assertEquals(listOf("running"), calls)
    }

    @Test
    fun refreshWorkStartSkipsWidgetUpdateWhenExistingNewsCanRemainVisible() = runBlocking {
        val calls = mutableListOf<String>()

        val started = prepareRefreshWork(
            markRunning = { calls += "running"; true },
            enqueueCleanup = { calls += "cleanup" },
            shouldUpdateWidget = { false },
            updateWidget = { calls += "widget" },
        )

        assertTrue(started)
        assertEquals(listOf("running", "cleanup"), calls)
    }

    @Test
    fun refreshStartRedrawDecisionDependsOnExistingData() {
        assertEquals(true, shouldRedrawWhenRefreshStarts(WidgetSettings()))
        assertEquals(
            false,
            shouldRedrawWhenRefreshStarts(
                WidgetSettings(news = listOf(NewsItem("title", "url"))),
            ),
        )
        assertEquals(true, shouldRedrawWhenWeatherRefreshStarts(WidgetSettings()))
        assertEquals(
            false,
            shouldRedrawWhenWeatherRefreshStarts(
                WidgetSettings(weatherCode = 0, temperatureCelsius = 20.0),
            ),
        )
    }

    @Test
    fun finishRefreshVerifiesOwnedStateBeforeFinalRedraw() = runBlocking {
        val calls = mutableListOf<String>()
        val finishedState = WidgetSettings(
            lastRefreshFinishedAtMillis = 2_000L,
            lastRefreshResult = RefreshResult.Success,
        )

        val result = finishRefreshAndRedraw(
            finishRefresh = { calls += "finish"; true },
            readSettings = { calls += "read"; finishedState },
            clearRefreshState = { calls += "clear" },
            redrawWidgets = { calls += "redraw"; true },
        )

        assertTrue(result)
        assertEquals(listOf("finish", "read", "redraw"), calls)
    }

    @Test
    fun finishRefreshDoesNotTouchNewGenerationWhenOwnershipWasLost() = runBlocking {
        val calls = mutableListOf<String>()

        val result = finishRefreshAndRedraw(
            finishRefresh = { calls += "finish"; false },
            readSettings = { calls += "read"; WidgetSettings() },
            clearRefreshState = { calls += "clear" },
            redrawWidgets = { calls += "redraw"; true },
        )

        assertTrue(result)
        assertEquals(listOf("finish", "redraw"), calls)
    }

    @Test
    fun finishRefreshStillRedrawsWhenStateVerificationFails() = runBlocking {
        val calls = mutableListOf<String>()

        val result = finishRefreshAndRedraw(
            finishRefresh = { calls += "finish"; true },
            readSettings = { calls += "read"; error("read failed") },
            clearRefreshState = { calls += "clear" },
            redrawWidgets = { calls += "redraw"; true },
        )

        assertTrue(result)
        assertEquals(listOf("finish", "read", "redraw"), calls)
    }

    @Test
    fun scheduledTickDoesNotRepeatWhileARefreshIsQueuedOrRunning() {
        val queued = WidgetSettings(
            updateIntervalMinutes = 60L,
            newsUpdatedAtMillis = 10_000L,
            refreshQueued = true,
            lastRefreshStartedAtMillis = 1L,
        )
        val running = queued.copy(refreshQueued = false, newsRefreshing = true)

        assertFalse(queued.isRefreshDue(3_600_001L, scheduledTick = true))
        assertFalse(running.isRefreshDue(3_600_001L, scheduledTick = true))
    }

    @Test
    fun immediateRefreshIsNotExpeditedOnPreAndroid12() {
        assertFalse(shouldRequestExpeditedWork(30))
        assertTrue(shouldRequestExpeditedWork(31))
    }

    @Test
    fun userRefreshAppendsAfterExistingWorkToPreservePendingIntents() {
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, RefreshWorker.userEnqueuePolicy())
    }

    @Test
    fun periodicRefreshKeepsActiveWork() {
        val settings = WidgetSettings(newsRefreshing = true, refreshStartedAtMillis = 1_000L)

        assertEquals(ExistingWorkPolicy.KEEP, RefreshWorker.periodicEnqueuePolicy(settings, 2_000L))
    }

    @Test
    fun periodicRefreshKeepsQueuedWorkEvenAfterRunningTimeoutWindow() {
        val settings = WidgetSettings(refreshQueued = true)

        assertEquals(
            ExistingWorkPolicy.KEEP,
            RefreshWorker.periodicEnqueuePolicy(settings, REFRESH_ACTIVE_TIMEOUT_MILLIS + 10_000L),
        )
    }

    @Test
    fun periodicRefreshReplacesStaleRunningWork() {
        val settings = WidgetSettings(newsRefreshing = true, refreshStartedAtMillis = 1_000L)

        assertEquals(
            ExistingWorkPolicy.REPLACE,
            RefreshWorker.periodicEnqueuePolicy(settings, 1_000L + REFRESH_ACTIVE_TIMEOUT_MILLIS),
        )
    }

    @Test
    fun transientFailureClassificationDoesNotRetryPermanentRssFailures() {
        assertFalse(isTransientFailure(RssHttpException(404)))
        assertFalse(isTransientFailure(EmptyRssException("Top")))
        assertFalse(isTransientFailure(RssParseException(IllegalStateException("bad xml"))))
    }

    @Test
    fun transientFailureClassificationRetriesTemporaryFailures() {
        assertTrue(isTransientFailure(RssHttpException(500)))
        assertTrue(isTransientFailure(RssHttpException(429)))
        assertTrue(isTransientFailure(SocketTimeoutException("timeout")))
        assertTrue(isTransientFailure(WeatherHttpException(503)))
        assertFalse(isTransientFailure(IllegalStateException("Weather request failed: HTTP 503")))
    }

    @Test
    fun periodicIntervalClampsTenMinutesToFifteen() {
        assertEquals(15L, RefreshWorker.periodicIntervalMinutes(10L))
    }

    @Test
    fun periodicIntervalKeepsSupportedSettings() {
        assertEquals(15L, RefreshWorker.periodicIntervalMinutes(15L))
        assertEquals(30L, RefreshWorker.periodicIntervalMinutes(30L))
        assertEquals(60L, RefreshWorker.periodicIntervalMinutes(60L))
    }
}
