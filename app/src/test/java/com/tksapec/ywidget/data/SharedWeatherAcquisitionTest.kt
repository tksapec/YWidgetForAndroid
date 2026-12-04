package com.tksapec.ywidget.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedWeatherAcquisitionTest {
    @Test
    fun identicalResolvedCoordinatesFetchOnceAndShortestIntervalMakesSharedKeyDue() = runBlocking {
        val coordinator = SharedWeatherAcquisitionCoordinator()
        val key = weatherRequestKey(35.0, 139.0)
        val demands = listOf(
            WeatherFetchDemand("widget-a", key, 35.0, 139.0, 60, 100_000, false),
            WeatherFetchDemand("widget-b", key, 35.0, 139.0, 10, 100_000, false),
        )
        var calls = 0
        val results = coordinator.fetchDue(demands, 100_000 + 11 * 60_000) { lat, lon ->
            calls++
            "${lat}_${lon}"
        }
        assertEquals(1, calls)
        assertEquals(setOf("widget-a", "widget-b"), results.single().owners)
    }

    @Test
    fun differentExactCoordinatesRemainSeparateAndRunBudgetIsBounded() = runBlocking {
        val coordinator = SharedWeatherAcquisitionCoordinator()
        val demands = (0 until MAX_WEATHER_LOCATIONS_PER_RUN + 1).map { index ->
            val lat = 20.0 + index * 0.001
            WeatherFetchDemand("owner-$index", weatherRequestKey(lat, 139.0), lat, 139.0, 10, 0, true)
        }
        var calls = 0
        val results = coordinator.fetchDue(demands, 1_000) { _, _ -> ++calls }
        assertEquals(MAX_WEATHER_LOCATIONS_PER_RUN, calls)
        assertEquals(MAX_WEATHER_LOCATIONS_PER_RUN, results.map { it.requestKey }.distinct().size)
        assertTrue(results.map { it.requestKey }.distinct().size == results.size)
    }
}
