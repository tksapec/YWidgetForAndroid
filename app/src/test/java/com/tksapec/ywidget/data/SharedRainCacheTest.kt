package com.tksapec.ywidget.data

import org.junit.Assert.*
import org.junit.Test

class SharedRainCacheTest {
    @Test fun exactLocationsHaveIndependentOpaqueKeys() {
        assertNotEquals(rainRequestKey(35.0, 139.0), rainRequestKey(35.00001, 139.0))
        assertEquals(64, rainRequestKey(35.0, 139.0).length)
        assertThrows(IllegalArgumentException::class.java) { rainRequestKey(Double.NaN, 0.0) }
    }

    @Test fun projectionIsBoundToWidgetIncarnationAndRevision() {
        val key = rainRequestKey(35.0, 139.0)
        val envelope = SharedRainCacheEnvelope(
            records = listOf(SharedRainRecord(key, RainAlertLevel.Soon.name, 24, 50_000L, 1.0, true, 40_000L)),
            bindings = listOf(SharedRainBinding(4, "instance-0001", 2, key)),
        )
        assertEquals(RainAlertLevel.Soon, projectSharedRain(envelope, 4, "instance-0001", 2)?.level)
        assertNull(projectSharedRain(envelope, 4, "instance-0001", 3))
        assertNull(projectSharedRain(envelope, 4, "instance-0002", 2))
    }

    @Test fun unknownSchemaAndOversizeRemainReadOnly() {
        assertFalse(decodeSharedRainCache("{\"schemaVersion\":99}").writable)
        assertFalse(decodeSharedRainCache(" ".repeat(MAX_SHARED_RAIN_CACHE_BYTES + 1)).writable)
    }

    @Test fun expiryInvalidatesOnlyExpiredRegionRecord() {
        val expiredKey = rainRequestKey(35.0, 139.0)
        val freshKey = rainRequestKey(43.0, 141.0)
        val at = 10_000_000L
        val result = expireStaleSharedRainRecords(SharedRainCacheEnvelope(records = listOf(
            SharedRainRecord(expiredKey, RainAlertLevel.Soon.name, 25, at - 100_000L, 1.0, false, at - 5_000_000L),
            SharedRainRecord(freshKey, RainAlertLevel.Soon.name, 25, at + 1_500_000L, 1.0, false, at - 1_000L),
        )), at)
        assertEquals(RainAlertLevel.None.name, result.records.first { it.requestKey == expiredKey }.level)
        assertNull(result.records.first { it.requestKey == expiredKey }.predictedStartAtMillis)
        assertEquals(RainAlertLevel.Soon.name, result.records.first { it.requestKey == freshKey }.level)
    }

    @Test fun expiryAlsoClearsPredictionsAndTimeline() {
        val key = rainRequestKey(35.0, 139.0)
        val at = 10_000_000L
        val point = RainTimelineEntry("center", "Forecast", at, 1.0)
        val result = expireStaleSharedRainRecords(SharedRainCacheEnvelope(records = listOf(
            SharedRainRecord(key, RainAlertLevel.Raining.name, updatedAtMillis = at - 1_000_000L,
                timeline = listOf(point), predictedStartAtMillis = at, predictedEndAtMillis = at + 1_000L),
        )), at).records.single()
        assertTrue(result.timeline.isEmpty())
        assertNull(result.predictedStartAtMillis)
        assertNull(result.predictedEndAtMillis)
    }

    @Test fun boundedMaximumEnvelopeEncodesWithinStorageLimit() {
        val records = (0 until MAX_SHARED_RAIN_RECORDS).map { index ->
            val key = rainRequestKey(30.0 + index / 100.0, 130.0)
            val points = (0 until 120).map { point ->
                RainTimelineEntry("center", "Forecast", 1_000_000L + point * 60_000L, point / 10.0)
            }
            SharedRainRecord(key, RainAlertLevel.Soon.name, updatedAtMillis = 10_000L + index, timeline = points)
        }
        val bindings = records.mapIndexed { index, record -> SharedRainBinding(index + 1, "instance-$index", 1L, record.requestKey) }
        val bounded = boundSharedRainCache(SharedRainCacheEnvelope(records = records, bindings = bindings))
        val encoded = encodeSharedRainCache(bounded)
        assertNotNull(encoded)
        assertTrue(encoded!!.toByteArray(Charsets.UTF_8).size <= MAX_SHARED_RAIN_CACHE_BYTES)
        assertTrue(bounded.records.all { it.timeline.size <= MAX_RAIN_TIMELINE_POINTS })
    }

    @Test fun bindingCapacityRetainsCommonOwnerAlongsideAllPersonalOwners() {
        val personal = (1..64).map { id -> SharedRainBinding(id, "instance-$id", 1L, null) }
        val common = SharedRainBinding(null, null, 99L, null)
        val bounded = boundSharedRainCache(SharedRainCacheEnvelope(bindings = listOf(common) + personal))
        assertEquals(65, bounded.bindings.size)
        assertTrue(bounded.bindings.any { it.appWidgetId == null })
    }
}
