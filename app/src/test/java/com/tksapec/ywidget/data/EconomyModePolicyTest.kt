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
}
