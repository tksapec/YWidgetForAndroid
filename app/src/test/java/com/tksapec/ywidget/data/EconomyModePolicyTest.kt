package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EconomyModePolicyTest {
    @Test
    fun effectiveIntervalDoublesOnlyPeriodicPreferenceAndNeverMutatesDesiredValue() {
        assertEquals(15L, effectiveUpdateIntervalMinutes(15, false))
        assertEquals(30L, effectiveUpdateIntervalMinutes(15, true))
        assertEquals(60L, effectiveUpdateIntervalMinutes(30, true))
        assertEquals(120L, effectiveUpdateIntervalMinutes(60, true))
    }

    @Test
    fun duePlannerHonorsExtendedIntervalAndStillAllowsManualRefresh() {
        val settings = WidgetSettings(
            updateIntervalMinutes = 15,
            economyModeEnabled = true,
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            weatherUpdatedAtMillis = 1_000_000L,
        )
        assertFalse(settings.isWeatherRefreshDue(1_000_000L + 20 * 60_000L))
        assertTrue(settings.isWeatherRefreshDue(1_000_000L + 30 * 60_000L))
        // A manual refresh is planned with dueOnly=false by the production worker path.
        assertTrue(planRefreshRequests(settings, nowMillis = 1_000_000L, dueOnly = false, retryAttempt = false).weather)
    }

    @Test
    fun terminalNewsFailureUsesOwnerEconomyIntervalWhileFastOwnerDrivesOtherCategory() {
        val now = 10_000_000L
        val profiles = listOf(
            WidgetNewsProfile(1, false, setOf(NewsCategory.Top), 10L, true),
            WidgetNewsProfile(2, true, setOf(NewsCategory.Domestic), 60L, true),
        )
        val cache = NewsCategoryCacheEnvelope(records = listOf(
            NewsCategoryCacheRecord(NewsCategory.Top.name, emptyList(), lastAttemptAtMillis = now),
            NewsCategoryCacheRecord(
                NewsCategory.Domestic.name,
                emptyList(),
                successAtMillis = 0L,
                lastAttemptAtMillis = now,
                retryPending = false,
                unresolvedFailure = true,
            ),
        ))
        assertEquals(setOf(NewsCategory.Top), planSharedNewsCategories(
            profiles, cache, emptySet(), now + 20 * 60_000L, 60L, dueOnly = true, retryAttempt = false,
        ))
        assertTrue(NewsCategory.Domestic in planSharedNewsCategories(
            profiles, cache, emptySet(), now + 120 * 60_000L, 60L, dueOnly = true, retryAttempt = false,
        ))
    }

    @Test
    fun terminalWeatherFailureIsThrottledByEachOwnersEffectiveInterval() = kotlinx.coroutines.runBlocking {
        val now = 20_000_000L
        val fastKey = weatherRequestKey(35.0, 139.0)
        val longKey = weatherRequestKey(36.0, 140.0)
        val demands = listOf(
            WeatherFetchDemand("fast", fastKey, 35.0, 139.0, 20L, now, force = false),
            WeatherFetchDemand("long", longKey, 36.0, 140.0, 120L, now, force = false),
        )
        val coordinator = SharedWeatherAcquisitionCoordinator()
        val atTwenty = coordinator.fetchDue(demands, now + 20 * 60_000L) { lat, _ -> lat }
        assertEquals(listOf(fastKey), atTwenty.map { it.requestKey })
        val atTwoHours = coordinator.fetchDue(demands, now + 120 * 60_000L) { lat, _ -> lat }
        assertEquals(setOf(fastKey, longKey), atTwoHours.map { it.requestKey }.toSet())
    }

    @Test
    fun failedLocationResolutionThrottlesFirstForecastAttemptByOwnerInterval() {
        val failedAt = 30_000_000L
        val settings = WidgetSettings(
            updateIntervalMinutes = 60,
            economyModeEnabled = true,
            weatherEnabled = true,
            weatherForecastEnabled = true,
            weatherLocationMode = WeatherLocationMode.Current,
            weatherAttemptAtMillis = failedAt,
            weatherForecastAttemptAtMillis = 0L,
            weatherForecast = null,
        )
        assertFalse(settings.isWeatherRefreshDue(failedAt + 20 * 60_000L, scheduledTick = true))
        assertTrue(settings.isWeatherRefreshDue(failedAt + 120 * 60_000L, scheduledTick = true))
        assertTrue(settings.copy(weatherForecastRetryPending = true)
            .isWeatherRefreshDue(failedAt + 20 * 60_000L, scheduledTick = true))
    }
}
