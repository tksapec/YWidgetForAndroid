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
        assertEquals(RefreshRequestPlan(news = true, weather = false), newsOnlyPlan)
        val weatherOnlyPlan = planRefreshRequests(newsFreshWeatherStale, now, dueOnly = true)
        assertEquals(RefreshRequestPlan(news = false, weather = true), weatherOnlyPlan)
        assertEquals(
            RefreshRequestPlan(news = true, weather = true),
            planRefreshRequests(newsFreshWeatherStale, now, dueOnly = false),
        )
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
