package com.tksapec.ywidget.data

import kotlinx.coroutines.CancellationException

internal data class WeatherFetchDemand(
    val ownerToken: String,
    val requestKey: String,
    val latitude: Double,
    val longitude: Double,
    val intervalMinutes: Long,
    val lastAttemptAtMillis: Long,
    val force: Boolean = false,
)

internal data class WeatherFetchOutcome<T>(
    val requestKey: String,
    val owners: Set<String>,
    val value: T?,
    val failure: Throwable?,
)

internal class SharedWeatherAcquisitionCoordinator(
    private val maximumUniqueLocationsPerRun: Int = DEFAULT_MAX_WEATHER_LOCATIONS_PER_RUN,
) {
    init { require(maximumUniqueLocationsPerRun in 1..MAX_WEATHER_LOCATIONS_PER_RUN) }

    suspend fun <T> fetchDue(
        demands: List<WeatherFetchDemand>,
        nowMillis: Long,
        fetch: suspend (latitude: Double, longitude: Double) -> T,
    ): List<WeatherFetchOutcome<T>> {
        val groups = demands.groupBy { demand ->
            require(weatherRequestKey(demand.latitude, demand.longitude) == demand.requestKey)
            demand.requestKey
        }.mapValues { (_, owners) ->
            require(owners.map { it.latitude to it.longitude }.distinct().size == 1) { "A shared weather key mapped to different coordinates" }
            owners
        }
        val due = groups.filterValues { owners -> owners.any { demand ->
            demand.force || demand.lastAttemptAtMillis <= 0L || demand.lastAttemptAtMillis > nowMillis ||
                nowMillis - demand.lastAttemptAtMillis >= demand.intervalMinutes.coerceAtLeast(1L)
                    .coerceAtMost(Long.MAX_VALUE / 60_000L) * 60_000L
        } }.entries.sortedWith(
            compareBy<Map.Entry<String, List<WeatherFetchDemand>>> { entry -> entry.value.minOf { it.lastAttemptAtMillis } }
                .thenBy { it.key },
        ).take(maximumUniqueLocationsPerRun)

        val outcomes = mutableListOf<WeatherFetchOutcome<T>>()
        for ((requestKey, owners) in due) {
            val location = owners.first()
            try {
                outcomes += WeatherFetchOutcome(requestKey, owners.mapTo(mutableSetOf()) { it.ownerToken }, fetch(location.latitude, location.longitude), null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                outcomes += WeatherFetchOutcome<T>(requestKey, owners.mapTo(mutableSetOf()) { it.ownerToken }, null, error)
            }
        }
        return outcomes
    }
}

internal const val MAX_WEATHER_LOCATIONS_PER_RUN = 16
internal const val DEFAULT_MAX_WEATHER_LOCATIONS_PER_RUN = 16
