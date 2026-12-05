package com.tksapec.ywidget.data

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sqrt

internal const val RAIN_CENTER_PROBE_ID: String = "center"
internal const val RAIN_ALERT_THRESHOLD_MM_PER_HOUR: Double = 0.5
internal const val RAIN_ALERT_RADIUS_KM: Double = 3.0
internal const val RAIN_CENTER_FORECAST_HORIZON_MINUTES: Int = 60
internal const val RAIN_NEARBY_FORECAST_HORIZON_MINUTES: Int = 30
internal const val RAIN_ALERT_MAX_AGE_MILLIS: Long = 45 * 60 * 1_000L
internal const val RAINING_ALERT_MAX_AGE_MILLIS: Long = 15 * 60 * 1_000L
internal const val IMMINENT_ALERT_MAX_AGE_MILLIS: Long = 20 * 60 * 1_000L
internal const val SOON_ALERT_MAX_AGE_MILLIS: Long = 30 * 60 * 1_000L
internal const val HEAVY_RAIN_THRESHOLD_MM_PER_HOUR: Double = 10.0
internal const val MODERATE_RAIN_THRESHOLD_MM_PER_HOUR: Double = 2.0
private const val MINUTE_MILLIS: Long = 60_000L
private const val RAIN_FORECAST_PAST_GRACE_MILLIS: Long = 5 * MINUTE_MILLIS
private const val RAIN_ALERT_EXPIRY_GRACE_MILLIS: Long = 1_000L

enum class RainAlertLevel {
    None,
    Watch,
    Soon,
    Imminent,
    Raining,
    ;

    companion object {
        fun fromName(name: String?): RainAlertLevel = entries.firstOrNull { it.name == name } ?: None
    }
}

internal enum class RainObservationType {
    Observation,
    Forecast,
}

internal data class RainProbePoint(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val isCenter: Boolean = false,
)

internal data class RainObservation(
    val probeId: String,
    val type: RainObservationType,
    val timestampMillis: Long,
    val rainfallMmPerHour: Double,
)

@kotlinx.serialization.Serializable
data class RainTimelineEntry(
    val probeId: String,
    val type: String,
    val timestampMillis: Long,
    val rainfallMmPerHour: Double,
)

data class RainAlertState(
    val level: RainAlertLevel,
    val minutesUntilRain: Int? = null,
    val rainAtMillis: Long? = null,
    val rainfallMmPerHour: Double? = null,
    val nearbyOnly: Boolean = false,
    val updatedAtMillis: Long,
    val timeline: List<RainTimelineEntry> = emptyList(),
    val predictedStartAtMillis: Long? = null,
    val predictedEndAtMillis: Long? = null,
    val nearbyRainForecast: Boolean? = null,
) {
    val isActive: Boolean
        get() = level != RainAlertLevel.None
}

data class RainAlertWriteGuard(
    val expectedRainGeneration: Long,
    val expectedCurrentLatitude: Double? = null,
    val expectedCurrentLongitude: Double? = null,
    val expectedCurrentLocationAtMillis: Long? = null,
) {
    val tracksCurrentLocation: Boolean
        get() = expectedCurrentLatitude != null &&
            expectedCurrentLongitude != null &&
            expectedCurrentLocationAtMillis != null
}

internal fun rainAlertWriteGuardMatches(
    currentRainGeneration: Long,
    currentLatitude: Double?,
    currentLongitude: Double?,
    currentLocationAtMillis: Long,
    guard: RainAlertWriteGuard,
): Boolean {
    if (currentRainGeneration != guard.expectedRainGeneration) return false
    if (!guard.tracksCurrentLocation) return true

    val capturedAt = guard.expectedCurrentLocationAtMillis!!
    if (currentLocationAtMillis > capturedAt) return false
    if (currentLocationAtMillis < capturedAt) return true
    return currentLatitude == guard.expectedCurrentLatitude &&
        currentLongitude == guard.expectedCurrentLongitude
}

internal fun buildRainProbePoints(
    latitude: Double,
    longitude: Double,
    radiusKm: Double = RAIN_ALERT_RADIUS_KM,
): List<RainProbePoint> {
    require(latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0)
    require(radiusKm.isFinite() && radiusKm >= 0.0)
    val safeRadiusKm = radiusKm.coerceAtLeast(0.0)
    val latitudeRadians = Math.toRadians(latitude)
    val kilometersPerDegreeLatitude = 111.32
    val kilometersPerDegreeLongitude = (111.32 * cos(latitudeRadians)).coerceAtLeast(0.01)
    val northSouthDelta = safeRadiusKm / kilometersPerDegreeLatitude
    val eastWestDelta = safeRadiusKm / kilometersPerDegreeLongitude
    val diagonalScale = 1.0 / sqrt(2.0)

    fun point(id: String, northFactor: Double, eastFactor: Double): RainProbePoint = RainProbePoint(
        id = id,
        latitude = (latitude + northSouthDelta * northFactor).coerceIn(-90.0, 90.0),
        longitude = normalizeLongitude(longitude + eastWestDelta * eastFactor),
    )

    val points = listOf(
        RainProbePoint(RAIN_CENTER_PROBE_ID, latitude, normalizeLongitude(longitude), isCenter = true),
        point("n", 1.0, 0.0),
        point("ne", diagonalScale, diagonalScale),
        point("e", 0.0, 1.0),
        point("se", -diagonalScale, diagonalScale),
        point("s", -1.0, 0.0),
        point("sw", -diagonalScale, -diagonalScale),
        point("w", 0.0, -1.0),
        point("nw", diagonalScale, -diagonalScale),
    )
    require(points.map { it.id }.toSet().size == points.size)
    require(points.map { it.latitude to it.longitude }.toSet().size == points.size)
    require(points.all { it.latitude.isFinite() && it.longitude.isFinite() })
    return points
}

internal fun evaluateRainAlert(
    observations: List<RainObservation>,
    evaluatedAtMillis: Long,
): RainAlertState {
    val validObservations = observations.asSequence()
        .filter { observation ->
            observation.probeId.length <= 8 && observation.timestampMillis > 0L && observation.rainfallMmPerHour.isFinite() &&
                observation.rainfallMmPerHour in 0.0..500.0 && when (observation.type) {
                RainObservationType.Observation -> observation.timestampMillis <= evaluatedAtMillis &&
                    evaluatedAtMillis - observation.timestampMillis <= RAIN_ALERT_MAX_AGE_MILLIS
                RainObservationType.Forecast -> observation.timestampMillis >= evaluatedAtMillis &&
                    observation.timestampMillis <= evaluatedAtMillis + RAIN_CENTER_FORECAST_HORIZON_MINUTES * MINUTE_MILLIS
            }
        }
        .toList()
    val centerTimeline = validObservations.filter { it.probeId == RAIN_CENTER_PROBE_ID }
        .let { center ->
            center.filter { it.type == RainObservationType.Observation }.sortedByDescending { it.timestampMillis }.take(32) +
                center.filter { it.type == RainObservationType.Forecast }.sortedBy { it.timestampMillis }.take(64)
        }
    val neighborIds = setOf("n", "ne", "e", "se", "s", "sw", "w", "nw")
    val validNeighborForecasts = validObservations.filter { it.probeId in neighborIds && it.type == RainObservationType.Forecast &&
        it.timestampMillis >= evaluatedAtMillis && it.timestampMillis <= evaluatedAtMillis + RAIN_NEARBY_FORECAST_HORIZON_MINUTES * MINUTE_MILLIS }
    val nearbySummary = if (neighborIds.all { id -> validNeighborForecasts.any { it.probeId == id } })
        validNeighborForecasts.any { it.rainfallMmPerHour >= RAIN_ALERT_THRESHOLD_MM_PER_HOUR } else null
    val timeline = (centerTimeline + validObservations.filterNot { it.probeId == RAIN_CENTER_PROBE_ID }
        .sortedByDescending { it.timestampMillis }.take((120 - centerTimeline.size).coerceAtLeast(0)))
        .distinctBy { Triple(it.probeId, it.type, it.timestampMillis) }
        .sortedWith(compareBy<RainObservation> { it.timestampMillis }.thenBy { it.probeId }.thenBy { it.type.name })
        .take(120)
        .map { RainTimelineEntry(it.probeId, it.type.name, it.timestampMillis, it.rainfallMmPerHour) }
        .toList()
    val centerForecast = validObservations.asSequence()
        .filter { it.probeId == RAIN_CENTER_PROBE_ID && it.type == RainObservationType.Forecast &&
            it.timestampMillis >= evaluatedAtMillis && it.timestampMillis <= evaluatedAtMillis + RAIN_CENTER_FORECAST_HORIZON_MINUTES * MINUTE_MILLIS }
        .sortedBy { it.timestampMillis }
        .toList()
    val currentlyRainingAtCenter = validObservations.asSequence()
        .filter { it.probeId == RAIN_CENTER_PROBE_ID && it.type == RainObservationType.Observation && it.timestampMillis <= evaluatedAtMillis }
        .maxByOrNull { it.timestampMillis }
        ?.rainfallMmPerHour?.let { it >= RAIN_ALERT_THRESHOLD_MM_PER_HOUR } == true
    val predictedStart = if (currentlyRainingAtCenter) null else
        centerForecast.firstOrNull { it.rainfallMmPerHour >= RAIN_ALERT_THRESHOLD_MM_PER_HOUR }?.timestampMillis
    val endSearchStart = predictedStart ?: evaluatedAtMillis.takeIf { currentlyRainingAtCenter }
    val predictedEnd = endSearchStart?.let { start ->
        centerForecast.firstOrNull { it.timestampMillis > start && it.rainfallMmPerHour < RAIN_ALERT_THRESHOLD_MM_PER_HOUR }?.timestampMillis
    }
    val baseTimestamp = validObservations
        .filter { it.probeId == RAIN_CENTER_PROBE_ID && it.type == RainObservationType.Observation }
        .maxOfOrNull { it.timestampMillis }
        ?: return RainAlertState(RainAlertLevel.None, updatedAtMillis = evaluatedAtMillis, timeline = timeline,
            predictedStartAtMillis = predictedStart, predictedEndAtMillis = predictedEnd, nearbyRainForecast = nearbySummary)

    val currentCenter = observations
        .filter {
            it.probeId == RAIN_CENTER_PROBE_ID &&
                it.type == RainObservationType.Observation &&
                it.timestampMillis == baseTimestamp
        }
        .maxByOrNull { it.rainfallMmPerHour }

    if (currentCenter != null && currentCenter.rainfallMmPerHour >= RAIN_ALERT_THRESHOLD_MM_PER_HOUR) {
        return RainAlertState(
            level = RainAlertLevel.Raining,
            minutesUntilRain = 0,
            rainAtMillis = baseTimestamp,
            rainfallMmPerHour = currentCenter.rainfallMmPerHour,
            nearbyOnly = false,
            updatedAtMillis = evaluatedAtMillis,
            timeline = timeline,
            predictedStartAtMillis = predictedStart,
            predictedEndAtMillis = predictedEnd,
            nearbyRainForecast = nearbySummary,
        )
    }

    val candidates = validObservations.mapNotNull { observation ->
        if (observation.rainfallMmPerHour < RAIN_ALERT_THRESHOLD_MM_PER_HOUR) return@mapNotNull null
        if (observation.probeId == RAIN_CENTER_PROBE_ID && observation.type == RainObservationType.Observation) {
            return@mapNotNull null
        }

        val minutes = ((observation.timestampMillis - baseTimestamp) / MINUTE_MILLIS).toInt()
        if (minutes < 0) return@mapNotNull null

        val nearbyOnly = observation.probeId != RAIN_CENTER_PROBE_ID
        val horizon = if (nearbyOnly) {
            RAIN_NEARBY_FORECAST_HORIZON_MINUTES
        } else {
            RAIN_CENTER_FORECAST_HORIZON_MINUTES
        }
        if (minutes > horizon) return@mapNotNull null

        RainCandidate(
            minutesUntilRain = minutes,
            rainAtMillis = observation.timestampMillis,
            rainfallMmPerHour = observation.rainfallMmPerHour,
            nearbyOnly = nearbyOnly,
        )
    }

    val candidate = candidates.minWithOrNull(
        compareBy<RainCandidate> { it.minutesUntilRain }
            .thenBy { it.nearbyOnly },
    ) ?: return RainAlertState(RainAlertLevel.None, updatedAtMillis = evaluatedAtMillis, timeline = timeline,
        predictedStartAtMillis = predictedStart, predictedEndAtMillis = predictedEnd, nearbyRainForecast = nearbySummary)

    val level = levelForMinutes(candidate.minutesUntilRain)
    return RainAlertState(
        level = level,
        minutesUntilRain = candidate.minutesUntilRain,
        rainAtMillis = candidate.rainAtMillis,
        rainfallMmPerHour = candidate.rainfallMmPerHour,
        nearbyOnly = candidate.nearbyOnly,
        updatedAtMillis = evaluatedAtMillis,
        timeline = timeline,
        predictedStartAtMillis = predictedStart,
        predictedEndAtMillis = predictedEnd,
        nearbyRainForecast = nearbySummary,
    )
}

internal fun levelForMinutes(minutesUntilRain: Int): RainAlertLevel = when {
    minutesUntilRain <= 15 -> RainAlertLevel.Imminent
    minutesUntilRain <= 30 -> RainAlertLevel.Soon
    else -> RainAlertLevel.Watch
}

internal fun rainAlertMaxAgeMillis(level: RainAlertLevel): Long = when (level) {
    RainAlertLevel.Raining -> RAINING_ALERT_MAX_AGE_MILLIS
    RainAlertLevel.Imminent -> IMMINENT_ALERT_MAX_AGE_MILLIS
    RainAlertLevel.Soon -> SOON_ALERT_MAX_AGE_MILLIS
    RainAlertLevel.Watch -> RAIN_ALERT_MAX_AGE_MILLIS
    RainAlertLevel.None -> 0L
}

internal fun isRainAlertFresh(
    level: RainAlertLevel,
    updatedAtMillis: Long,
    nowMillis: Long,
): Boolean {
    val maxAgeMillis = rainAlertMaxAgeMillis(level)
    return maxAgeMillis > 0L && isTimestampFresh(
        timestampMillis = updatedAtMillis,
        nowMillis = nowMillis,
        maxAgeMillis = maxAgeMillis,
    )
}

internal fun remainingRainMinutes(rainAtMillis: Long?, nowMillis: Long): Int? {
    val rainAt = rainAtMillis ?: return null
    if (rainAt <= nowMillis) return 0
    return ceil((rainAt - nowMillis) / MINUTE_MILLIS.toDouble()).toInt()
}

internal fun effectiveRainAlertLevel(
    storedLevel: RainAlertLevel,
    rainAtMillis: Long?,
    fallbackMinutesUntilRain: Int?,
    nowMillis: Long,
): RainAlertLevel {
    if (storedLevel == RainAlertLevel.None || storedLevel == RainAlertLevel.Raining) return storedLevel
    val minutes = remainingRainMinutes(rainAtMillis, nowMillis) ?: fallbackMinutesUntilRain
    return minutes?.let(::levelForMinutes) ?: storedLevel
}

internal fun isEffectiveRainAlertFresh(
    storedLevel: RainAlertLevel,
    updatedAtMillis: Long,
    rainAtMillis: Long?,
    fallbackMinutesUntilRain: Int?,
    nowMillis: Long,
): Boolean {
    if (storedLevel == RainAlertLevel.Raining) {
        val observedAtMillis = minOf(rainAtMillis ?: updatedAtMillis, updatedAtMillis)
        return isRainAlertFresh(
            level = RainAlertLevel.Raining,
            updatedAtMillis = observedAtMillis,
            nowMillis = nowMillis,
        )
    }
    if (
        rainAtMillis != null &&
        nowMillis > rainAtMillis + RAIN_FORECAST_PAST_GRACE_MILLIS
    ) {
        return false
    }
    val effectiveLevel = effectiveRainAlertLevel(
        storedLevel = storedLevel,
        rainAtMillis = rainAtMillis,
        fallbackMinutesUntilRain = fallbackMinutesUntilRain,
        nowMillis = nowMillis,
    )
    return isRainAlertFresh(effectiveLevel, updatedAtMillis, nowMillis)
}

internal fun rainAlertExpiryAtMillis(alert: RainAlertState): Long? {
    if (!alert.isActive || alert.updatedAtMillis <= 0L) return null
    val updatedAt = alert.updatedAtMillis
    if (alert.level == RainAlertLevel.Raining) {
        val observedAtMillis = minOf(alert.rainAtMillis ?: updatedAt, updatedAt)
        return observedAtMillis + RAINING_ALERT_MAX_AGE_MILLIS + RAIN_ALERT_EXPIRY_GRACE_MILLIS
    }

    val rainAt = alert.rainAtMillis ?: run {
        val maxAge = rainAlertMaxAgeMillis(alert.level)
        return if (maxAge > 0L) updatedAt + maxAge + RAIN_ALERT_EXPIRY_GRACE_MILLIS else null
    }
    val levelAtUpdate = effectiveRainAlertLevel(
        storedLevel = alert.level,
        rainAtMillis = rainAt,
        fallbackMinutesUntilRain = alert.minutesUntilRain,
        nowMillis = updatedAt,
    )
    val soonStart = maxOf(updatedAt, rainAt - 30L * MINUTE_MILLIS)
    val imminentStart = maxOf(updatedAt, rainAt - 15L * MINUTE_MILLIS)
    val candidates = mutableListOf<Long>()

    if (levelAtUpdate == RainAlertLevel.Watch) {
        val watchExpiry = updatedAt + RAIN_ALERT_MAX_AGE_MILLIS + RAIN_ALERT_EXPIRY_GRACE_MILLIS
        if (watchExpiry < soonStart) candidates += watchExpiry
    }
    if (levelAtUpdate == RainAlertLevel.Watch || levelAtUpdate == RainAlertLevel.Soon) {
        val soonExpiry = maxOf(
            soonStart,
            updatedAt + SOON_ALERT_MAX_AGE_MILLIS + RAIN_ALERT_EXPIRY_GRACE_MILLIS,
        )
        if (soonExpiry < imminentStart) candidates += soonExpiry
    }
    candidates += maxOf(
        imminentStart,
        updatedAt + IMMINENT_ALERT_MAX_AGE_MILLIS + RAIN_ALERT_EXPIRY_GRACE_MILLIS,
    )

    val urgencyExpiry = candidates.minOrNull()
    val forecastExpiry = rainAt + RAIN_FORECAST_PAST_GRACE_MILLIS + RAIN_ALERT_EXPIRY_GRACE_MILLIS
    return if (urgencyExpiry == null) forecastExpiry else minOf(urgencyExpiry, forecastExpiry)
}

internal fun rainIntensityLabel(rainfallMmPerHour: Double?): String? = when {
    rainfallMmPerHour == null -> null
    rainfallMmPerHour >= HEAVY_RAIN_THRESHOLD_MM_PER_HOUR -> "強い雨"
    rainfallMmPerHour >= MODERATE_RAIN_THRESHOLD_MM_PER_HOUR -> "やや強い雨"
    else -> null
}

private data class RainCandidate(
    val minutesUntilRain: Int,
    val rainAtMillis: Long,
    val rainfallMmPerHour: Double,
    val nearbyOnly: Boolean,
)

private fun normalizeLongitude(longitude: Double): Double {
    if (!longitude.isFinite()) return Double.NaN
    var normalized = longitude % 360.0
    if (normalized > 180.0) normalized -= 360.0
    if (normalized < -180.0) normalized += 360.0
    return normalized
}
