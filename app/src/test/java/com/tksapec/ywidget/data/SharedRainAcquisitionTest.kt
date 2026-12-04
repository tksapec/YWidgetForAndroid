package com.tksapec.ywidget.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SharedRainAcquisitionTest {
    @Test fun deferredRegionsAdvanceAheadOfRecentlyAttemptedKeys() {
        val now = 60 * 60_000L
        val initial = (0 until 10).map { n ->
            val latitude = 10.0 + n
            RainFetchDemand("owner-$n", rainRequestKey(latitude, 30.0), latitude, 30.0, 0L)
        }
        val coordinator = SharedRainAcquisitionCoordinator()
        val first = coordinator.plan(initial, now)
        assertEquals(8, first.due.map { it.requestKey }.distinct().size)
        assertEquals(2, first.deferred.map { it.requestKey }.distinct().size)

        val attemptedAt = initial.map { demand ->
            if (demand.requestKey in first.due.map { it.requestKey }) demand.copy(lastFetchedAtMillis = now)
            else demand
        }
        val second = coordinator.plan(attemptedAt, now + 1_000L)
        assertEquals(first.deferred.map { it.requestKey }.toSet(), second.due.map { it.requestKey }.toSet())
    }

    @Test fun sameRegionCoalescesAndDifferentRegionRemainsSeparate() = runBlocking {
        val calls = mutableListOf<Pair<Double, Double>>()
        val one = rainRequestKey(35.0, 139.0)
        val two = rainRequestKey(43.0, 141.0)
        val result = SharedRainAcquisitionCoordinator().fetchDue(listOf(
            RainFetchDemand("a", one, 35.0, 139.0, 0L),
            RainFetchDemand("b", one, 35.0, 139.0, 0L),
            RainFetchDemand("c", two, 43.0, 141.0, 0L),
        ), nowMillis = 100_000L) { lat, lon -> calls += lat to lon; "ok" }
        assertEquals(2, calls.size)
        assertEquals(setOf("a", "b"), result.first { it.requestKey == one }.owners)
        assertEquals(setOf("c"), result.first { it.requestKey == two }.owners)
    }

    @Test fun boundedRegionsAndFailuresStayPerKey() = runBlocking {
        val demands = (0 until 10).map { n ->
            val lat = n.toDouble()
            RainFetchDemand("$n", rainRequestKey(lat, 10.0), lat, 10.0, 0L)
        }
        var count = 0
        val results = SharedRainAcquisitionCoordinator(2).fetchDue(demands, 100_000L) { lat, _ ->
            count++
            if (lat == 0.0) error("offline")
            lat
        }
        assertEquals(2, count)
        assertEquals(2, results.size)
        assertTrue(results.any { it.failure != null })
        assertEquals(8, demands.size - results.size)
    }
}
