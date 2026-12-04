package com.tksapec.ywidget.data

import kotlinx.coroutines.CancellationException

internal data class RainFetchDemand(
    val ownerToken: String,
    val requestKey: String,
    val latitude: Double,
    val longitude: Double,
    val lastFetchedAtMillis: Long,
    val force: Boolean = false,
)

internal data class RainFetchOutcome<T>(
    val requestKey: String,
    val owners: Set<String>,
    val value: T?,
    val failure: Throwable?,
)

internal class SharedRainAcquisitionCoordinator(
    private val maxUniqueRegionsPerRun: Int = DEFAULT_MAX_RAIN_REGIONS_PER_RUN,
) {
    init { require(maxUniqueRegionsPerRun in 1..MAX_RAIN_REGIONS_PER_RUN) }

    suspend fun <T> fetchDue(
        demands: List<RainFetchDemand>,
        nowMillis: Long,
        minimumIntervalMillis: Long = RAIN_ALERT_PERIOD_MILLIS,
        fetch: suspend (latitude: Double, longitude: Double) -> T,
    ): List<RainFetchOutcome<T>> {
        require(minimumIntervalMillis > 0L)
        val groups = demands.groupBy { demand ->
            require(rainRequestKey(demand.latitude, demand.longitude) == demand.requestKey)
            demand.requestKey
        }.mapValues { (_, owners) ->
            require(owners.map { it.latitude to it.longitude }.distinct().size == 1) { "A shared rain key mapped to different coordinates" }
            owners
        }
        val due = groups.filterValues { owners -> owners.any { demand ->
            demand.force || demand.lastFetchedAtMillis <= 0L || demand.lastFetchedAtMillis > nowMillis ||
                nowMillis - demand.lastFetchedAtMillis >= minimumIntervalMillis
        } }.entries.sortedWith(
            compareBy<Map.Entry<String, List<RainFetchDemand>>> { entry -> entry.value.minOf { it.lastFetchedAtMillis } }
                .thenBy { it.key },
        ).take(maxUniqueRegionsPerRun)
        val outcomes = mutableListOf<RainFetchOutcome<T>>()
        for ((key, owners) in due) {
            val target = owners.first()
            try {
                outcomes += RainFetchOutcome(key, owners.mapTo(mutableSetOf()) { it.ownerToken }, fetch(target.latitude, target.longitude), null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                outcomes += RainFetchOutcome<T>(key, owners.mapTo(mutableSetOf()) { it.ownerToken }, null, error)
            }
        }
        return outcomes
    }
}

internal const val MAX_RAIN_REGIONS_PER_RUN = 8
internal const val DEFAULT_MAX_RAIN_REGIONS_PER_RUN = 8
internal const val RAIN_ALERT_PERIOD_MILLIS = 15 * 60 * 1_000L
