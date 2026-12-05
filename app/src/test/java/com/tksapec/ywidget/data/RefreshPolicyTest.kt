package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshPolicyTest {
    @Test
    fun refreshGenerationMustMatchOwner() {
        assertTrue(refreshGenerationMatches(3L, 3L))
        assertFalse(refreshGenerationMatches(4L, 3L))
    }

    @Test
    fun legacyWorkerCanRunOnlyBeforeGenerationTrackingHasStarted() {
        assertEquals(0L, resolveWorkerRefreshGeneration(null, currentGeneration = 0L))
        assertNull(resolveWorkerRefreshGeneration(null, currentGeneration = 1L))
        assertNull(resolveWorkerRefreshGeneration(null, currentGeneration = 20L))
    }

    @Test
    fun workerWithExplicitGenerationKeepsItsGenerationForOwnershipCheck() {
        assertEquals(4L, resolveWorkerRefreshGeneration(4L, currentGeneration = 4L))
        assertEquals(3L, resolveWorkerRefreshGeneration(3L, currentGeneration = 4L))
    }

    @Test
    fun timestampFreshnessRejectsOldFutureAndMissingValues() {
        val now = 2_000_000L

        assertTrue(isTimestampFresh(now - 1_000L, now, 60_000L))
        assertFalse(isTimestampFresh(now - 60_001L, now, 60_000L))
        assertFalse(isTimestampFresh(now + 1L, now, 60_000L))
        assertFalse(isTimestampFresh(0L, now, 60_000L))
    }

    @Test
    fun freshLocationTimestampKeepsActualMeasurementTime() {
        assertEquals(
            1_950_000L,
            freshLocationTimestampOrNull(
                locationTimestampMillis = 1_950_000L,
                nowMillis = 2_000_000L,
                maxAgeMillis = 60_000L,
            ),
        )
        assertNull(
            freshLocationTimestampOrNull(
                locationTimestampMillis = 1_900_000L,
                nowMillis = 2_000_000L,
                maxAgeMillis = 60_000L,
            ),
        )
    }

    @Test
    fun retryableHttpStatusOnlyIncludesTransientResponses() {
        assertTrue(isRetryableHttpStatus(408))
        assertTrue(isRetryableHttpStatus(429))
        assertTrue(isRetryableHttpStatus(500))
        assertTrue(isRetryableHttpStatus(599))
        assertFalse(isRetryableHttpStatus(400))
        assertFalse(isRetryableHttpStatus(404))
    }

    @Test
    fun transientRetryStopsAfterThreeTotalAttempts() {
        assertTrue(shouldRetryTransientFailure(true, runAttemptCount = 0, maxAttempts = 3))
        assertTrue(shouldRetryTransientFailure(true, runAttemptCount = 1, maxAttempts = 3))
        assertFalse(shouldRetryTransientFailure(true, runAttemptCount = 2, maxAttempts = 3))
        assertFalse(shouldRetryTransientFailure(false, runAttemptCount = 0, maxAttempts = 3))
    }

    @Test
    fun widgetWorkTeardownUsesCurrentPlacementCount() {
        assertTrue(shouldTearDownWidgetWork(0))
        assertFalse(shouldTearDownWidgetWork(1))
        assertFalse(shouldTearDownWidgetWork(3))
        assertTrue(shouldClearWidgetStateAfterCancellation(0))
        assertFalse(shouldClearWidgetStateAfterCancellation(1))
    }

    @Test
    fun newsAndWeatherDueStatesAreIndependent() {
        val now = 10 * 60 * 60_000L
        val recent = now - 10 * 60_000L
        val stale = now - 70 * 60_000L
        val weatherFreshNewsStale = WidgetSettings(
            updateIntervalMinutes = 60,
            newsUpdatedAtMillis = stale,
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            weatherUpdatedAtMillis = recent,
        )
        assertTrue(weatherFreshNewsStale.isNewsRefreshDue(now))
        assertFalse(weatherFreshNewsStale.isWeatherRefreshDue(now))

        val newsFreshWeatherStale = weatherFreshNewsStale.copy(
            newsUpdatedAtMillis = recent,
            weatherUpdatedAtMillis = stale,
        )
        assertFalse(newsFreshWeatherStale.isNewsRefreshDue(now))
        assertTrue(newsFreshWeatherStale.isWeatherRefreshDue(now))

        val newsOnlyPlan = planRefreshRequests(weatherFreshNewsStale, now, dueOnly = true)
        assertEquals(
            RefreshRequestPlan(news = true, weather = false, newsCategories = weatherFreshNewsStale.selectedCategories),
            newsOnlyPlan,
        )
        val weatherOnlyPlan = planRefreshRequests(newsFreshWeatherStale, now, dueOnly = true)
        assertEquals(RefreshRequestPlan(news = false, weather = true), weatherOnlyPlan)
        assertEquals(
            RefreshRequestPlan(news = true, weather = true, newsCategories = newsFreshWeatherStale.selectedCategories),
            planRefreshRequests(newsFreshWeatherStale, now, dueOnly = false),
        )
    }

    @Test
    fun dueOnlyRetryTargetsOnlyTransientlyFailedNewsCategories() {
        val now = 10 * 60 * 60_000L
        val settings = WidgetSettings(
            selectedCategories = setOf(NewsCategory.Top, NewsCategory.World),
            newsUpdatedAtMillis = now,
            pendingNewsRetryCategories = setOf(NewsCategory.World),
        )

        assertEquals(
            RefreshRequestPlan(news = true, weather = false, newsCategories = setOf(NewsCategory.World)),
            planRefreshRequests(settings, now, dueOnly = true),
        )
    }

    @Test
    fun dueOnlyRetryTargetsOnlyWeatherWhenWeatherFailed() {
        val now = 10 * 60 * 60_000L
        val settings = WidgetSettings(
            newsUpdatedAtMillis = now,
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            weatherUpdatedAtMillis = now,
            pendingWeatherRetry = true,
        )

        assertEquals(
            RefreshRequestPlan(news = false, weather = true),
            planRefreshRequests(settings, now, dueOnly = true),
        )
    }

    @Test
    fun dueOnlyNoOpHasNoTargetsAndLegacyInputStillRequestsAllConfiguredServices() {
        val now = 10 * 60 * 60_000L
        val fresh = WidgetSettings(
            newsUpdatedAtMillis = now,
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            weatherUpdatedAtMillis = now,
        )

        assertEquals(RefreshRequestPlan(news = false, weather = false), planRefreshRequests(fresh, now, dueOnly = true))
        assertEquals(
            RefreshRequestPlan(news = true, weather = true, newsCategories = fresh.selectedCategories),
            planRefreshRequests(fresh, now, dueOnly = false),
        )
    }

    @Test
    fun retriesOnlyUsePersistedFailureTargetsEvenForManualInput() {
        val now = 10 * 60 * 60_000L
        val settings = WidgetSettings(
            selectedCategories = setOf(NewsCategory.Top, NewsCategory.World),
            newsUpdatedAtMillis = now,
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            weatherUpdatedAtMillis = now,
            pendingNewsRetryCategories = setOf(NewsCategory.World),
        )

        assertEquals(
            RefreshRequestPlan(news = true, weather = false, newsCategories = setOf(NewsCategory.World)),
            planRefreshRequests(settings, now, dueOnly = false, retryAttempt = true),
        )
        assertEquals(
            RefreshRequestPlan(news = false, weather = false),
            planRefreshRequests(settings.copy(pendingNewsRetryCategories = emptySet()), now, dueOnly = false, retryAttempt = true),
        )
        assertEquals(
            RefreshRequestPlan(news = true, weather = true, newsCategories = settings.selectedCategories),
            planRefreshRequests(settings, now, dueOnly = false, retryAttempt = false),
        )
    }

    @Test
    fun rapidCategoryChangesMergeAgainstTheOptimisticSelection() {
        val first = updateCategorySelection(setOf(NewsCategory.Top), NewsCategory.World, checked = true)
        val second = updateCategorySelection(first, NewsCategory.Sports, checked = true)
        assertEquals(setOf(NewsCategory.Top, NewsCategory.World, NewsCategory.Sports), second)
        assertEquals(
            setOf(NewsCategory.World, NewsCategory.Sports),
            updateCategorySelection(second, NewsCategory.Top, checked = false),
        )
    }

    @Test
    fun interruptedWorkerFallsBackToUnfinishedServicesWhenTargetsWereNotPersisted() {
        val settings = WidgetSettings(
            selectedCategories = setOf(NewsCategory.Top, NewsCategory.World),
            newsRefreshing = true,
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            weatherRefreshing = true,
        )
        assertEquals(
            RefreshRequestPlan(news = true, weather = true, newsCategories = settings.selectedCategories),
            planRefreshRequests(settings, 10_000L, dueOnly = false, retryAttempt = true),
        )
    }

    @Test
    fun interruptedWorkerDoesNotRepeatAlreadyCompletedServices() {
        val settings = WidgetSettings(
            selectedCategories = setOf(NewsCategory.Top, NewsCategory.World),
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            pendingNewsRetryCategories = setOf(NewsCategory.World),
            weatherRefreshing = true,
        )
        assertEquals(
            RefreshRequestPlan(news = true, weather = true, newsCategories = setOf(NewsCategory.World)),
            planRefreshRequests(settings, 10_000L, dueOnly = false, retryAttempt = true),
        )
    }

    @Test
    fun retryQueueIsNotMistakenForRefreshStateThatNeedsCleanup() {
        assertEquals(
            false,
            WidgetSettings(refreshQueued = true, refreshQueuedAtMillis = 1_000L)
                .needsRefreshStateCleanupAfterFinish(),
        )
        assertEquals(
            true,
            WidgetSettings(refreshQueued = true, refreshQueuedAtMillis = 0L)
                .needsRefreshStateCleanupAfterFinish(),
        )
    }

    @Test
    fun interruptedAttemptRequiresUnfinishedStartTimestamp() {
        assertEquals(
            true,
            WidgetSettings(refreshStartedAtMillis = 2_000L, lastRefreshFinishedAtMillis = 1_000L)
                .hasInterruptedRefreshAttempt(),
        )
        assertEquals(
            false,
            WidgetSettings(refreshStartedAtMillis = 2_000L, lastRefreshFinishedAtMillis = 3_000L)
                .hasInterruptedRefreshAttempt(),
        )
        assertEquals(false, WidgetSettings().hasInterruptedRefreshAttempt())
    }

    @Test
    fun retryTargetsRoundTripAndUnknownCategoriesAreIgnored() {
        val expected = RefreshRetryTargets(
            setOf(NewsCategory.Top, NewsCategory.World),
            weather = true,
            unresolvedNewsCategories = setOf(NewsCategory.Sports),
        )

        assertEquals(expected, decodeRefreshRetryTargets(encodeRefreshRetryTargets(expected)))
        assertEquals(
            RefreshRetryTargets(
                newsCategories = setOf(NewsCategory.World),
                weather = false,
                unresolvedNewsCategories = setOf(NewsCategory.World),
            ),
            decodeRefreshRetryTargets("v1|World,FutureCategory|0"),
        )
        assertEquals(RefreshRetryTargets(), decodeRefreshRetryTargets("not-a-valid-retry-state"))
    }

    @Test
    fun retryCategoriesContainOnlyTransientlyFailedServices() {
        val results = listOf(
            NewsCategory.Top to Result.success(listOf(NewsItem("ok", "https://example.test/top"))),
            NewsCategory.World to Result.failure<List<NewsItem>>(java.net.SocketTimeoutException()),
            NewsCategory.Sports to Result.failure<List<NewsItem>>(IllegalArgumentException("bad feed")),
        )

        assertEquals(
            setOf(NewsCategory.World),
            transientNewsRetryCategories(results) { it is java.io.IOException },
        )
    }

    @Test
    fun refreshResultMessagesCoverEachRequestedServiceCombination() {
        assertEquals("更新完了", refreshResultMessage(true, true, 2, 0))
        assertEquals("ニュース・天気取得失敗", refreshResultMessage(true, true, 0, 2))
        assertEquals("ニュース取得失敗", refreshResultMessage(true, false, 0, 1))
        assertEquals("天気取得失敗", refreshResultMessage(false, true, 0, 1))
        assertEquals("一部更新に失敗", refreshResultMessage(true, true, 1, 1))
        assertEquals("一部更新に失敗", refreshResultMessage(true, false, 1, 1))
    }

    @Test
    fun successfulRetryClearsOnlyTheCategoriesItResolved() {
        assertEquals(
            setOf(NewsCategory.Sports),
            unresolvedNewsCategoriesAfterAttempt(
                previousFailures = setOf(NewsCategory.World, NewsCategory.Sports),
                requestedCategories = setOf(NewsCategory.World),
                succeededCategories = setOf(NewsCategory.World),
                failedCategories = emptySet(),
                retryAttempt = true,
            ),
        )
        assertEquals(
            emptySet<NewsCategory>(),
            unresolvedNewsCategoriesAfterAttempt(
                previousFailures = setOf(NewsCategory.World),
                requestedCategories = setOf(NewsCategory.World),
                succeededCategories = setOf(NewsCategory.World),
                failedCategories = emptySet(),
                retryAttempt = true,
            ),
        )
    }

    @Test
    fun categorySelectorCanAlwaysKeepOneCategorySelected() {
        assertFalse(canToggleCategory(setOf(NewsCategory.Top), NewsCategory.Top))
        assertTrue(canToggleCategory(setOf(NewsCategory.Top), NewsCategory.World))
        assertTrue(canToggleCategory(setOf(NewsCategory.Top, NewsCategory.World), NewsCategory.Top))
    }

    @Test
    fun queueRecoveryWaitsForEnqueueWindowAndKeepsRealOfflineWork() {
        val queuedAt = 5_000L
        val settings = WidgetSettings(refreshQueued = true, refreshQueuedAtMillis = queuedAt)

        assertFalse(settings.isOrphanedQueuedRefresh(hasActiveWork = false, now = queuedAt + 1L))
        assertTrue(
            settings.isOrphanedQueuedRefresh(
                hasActiveWork = false,
                now = queuedAt + QUEUED_REFRESH_RECOVERY_GRACE_MILLIS,
            ),
        )
        assertFalse(
            settings.isOrphanedQueuedRefresh(
                hasActiveWork = true,
                now = queuedAt + QUEUED_REFRESH_RECOVERY_GRACE_MILLIS * 10L,
            ),
        )
        assertTrue(settings.isOrphanedQueuedRefresh(hasActiveWork = false, now = queuedAt - QUEUED_REFRESH_RECOVERY_GRACE_MILLIS))
        assertFalse(settings.copy(pendingWeatherRetry = true).isOrphanedQueuedRefresh(hasActiveWork = true, now = queuedAt + QUEUED_REFRESH_RECOVERY_GRACE_MILLIS * 10L))
    }

    @Test
    fun externalUrlRequiresHttpsAndHost() {
        assertTrue(isAllowedExternalUrl("https://news.yahoo.co.jp/a"))
        assertFalse(isAllowedExternalUrl("http://news.yahoo.co.jp/a"))
        assertFalse(isAllowedExternalUrl("javascript:alert(1)"))
        assertFalse(isAllowedExternalUrl("https:///missing-host"))
        assertFalse(isAllowedExternalUrl("https://user:secret@news.yahoo.co.jp/a"))
        assertFalse(isAllowedExternalUrl("https://news.yahoo.co.jp:bad/a"))
        assertFalse(isAllowedExternalUrl("https://news.yahoo.co.jp/a\nX-Test: x"))
        assertTrue(isAllowedExternalUrl("https://news.yahoo.co.jp:443/a"))
    }
}
