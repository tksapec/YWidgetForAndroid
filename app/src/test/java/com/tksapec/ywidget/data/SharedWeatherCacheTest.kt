package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SharedWeatherCacheTest {
    @Test
    fun requestKeyUsesProviderConditionsAndExactCoordinatePrecision() {
        val one = weatherRequestKey(35.681236, 139.767125)
        assertEquals(one, weatherRequestKey(35.681236, 139.767125))
        assertFalse(one == weatherRequestKey(35.681237, 139.767125))
        assertFalse(one == weatherRequestKey(35.681236, 139.767126))
        assertEquals(64, one.length)
        assertTrue(runCatching { weatherRequestKey(Double.NaN, 0.0) }.isFailure)
        assertTrue(runCatching { weatherRequestKey(0.0, 180.000001) }.isFailure)
    }

    @Test
    fun projectionIsBoundToWidgetIncarnationAndRevision() {
        val keyA = weatherRequestKey(35.0, 139.0)
        val keyB = weatherRequestKey(36.0, 140.0)
        val cache = SharedWeatherCacheEnvelope(
            results = listOf(
                SharedWeatherResultRecord(keyA, code = 1, temperatureCelsius = 20.5, validAtMillis = 1000, fetchedAtMillis = 2000),
                SharedWeatherResultRecord(keyB, code = 2, temperatureCelsius = 18.0, validAtMillis = 1100, fetchedAtMillis = 2100),
            ),
            bindings = listOf(
                SharedWeatherBinding(1, "incarnation-0001", 4, keyA, "Tokyo"),
                SharedWeatherBinding(2, "incarnation-0002", 7, keyB, "Osaka"),
            ),
        )
        assertEquals(20.5, projectSharedWeather(cache, 1, "incarnation-0001", 4, nowMillis = 2200)?.temperatureCelsius!!, 0.0)
        assertEquals("Osaka", projectSharedWeather(cache, 2, "incarnation-0002", 7, nowMillis = 2200)?.locationLabel)
        assertNull(projectSharedWeather(cache, 2, "incarnation-old", 7))
        assertNull(projectSharedWeather(cache, 2, "incarnation-0002", 8))
    }

    @Test
    fun unknownSchemaAndOversizedWeatherCacheAreReadOnly() {
        val json = Json { encodeDefaults = true }
        val unknown = json.encodeToString(SharedWeatherCacheEnvelope(schemaVersion = SHARED_WEATHER_CACHE_SCHEMA + 1))
        assertFalse(decodeSharedWeatherCache(unknown).writable)
        assertFalse(decodeSharedWeatherCache(" ".repeat(MAX_SHARED_WEATHER_CACHE_BYTES + 1)).writable)
        assertNotNull(encodeSharedWeatherCache(SharedWeatherCacheEnvelope()))
    }

    @Test
    fun bindingCapacityRetainsCommonOwnerAlongsideAllPersonalOwners() {
        val personal = (1..64).map { id -> SharedWeatherBinding(id, "instance-$id", 1L, null, null) }
        val common = SharedWeatherBinding(null, null, 99L, null, null)
        val bounded = boundSharedWeatherCache(SharedWeatherCacheEnvelope(bindings = listOf(common) + personal))
        assertEquals(65, bounded.bindings.size)
        assertTrue(bounded.bindings.any { it.appWidgetId == null })
    }
}
