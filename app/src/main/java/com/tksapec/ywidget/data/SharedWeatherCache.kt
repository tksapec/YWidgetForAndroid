package com.tksapec.ywidget.data

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SharedWeatherResultRecord(
    val requestKey: String,
    val code: Int? = null,
    val temperatureCelsius: Double? = null,
    val validAtMillis: Long = 0L,
    val fetchedAtMillis: Long = 0L,
    val lastAttemptAtMillis: Long = 0L,
    val lastError: String? = null,
    val retryPending: Boolean = false,
    val refreshing: Boolean = false,
    val refreshGeneration: Long? = null,
    val forecast: WeatherForecastSnapshot? = null,
    val forecastAttemptAtMillis: Long = 0L,
    val forecastRetryPending: Boolean = false,
)

@Serializable
data class SharedWeatherBinding(
    val appWidgetId: Int?,
    val incarnation: String?,
    val configRevision: Long,
    val requestKey: String?,
    val locationLabel: String?,
    val effectiveSettingsFingerprint: String? = null,
    val unresolvedError: String? = null,
    val retryPending: Boolean = false,
    val refreshing: Boolean = false,
    val refreshGeneration: Long? = null,
    val forecastRequestKey: String? = null,
    val forecastError: String? = null,
    val lastAttemptAtMillis: Long = 0L,
)

@Serializable
data class SharedWeatherCacheEnvelope(
    val schemaVersion: Int = SHARED_WEATHER_CACHE_SCHEMA,
    val results: List<SharedWeatherResultRecord> = emptyList(),
    val bindings: List<SharedWeatherBinding> = emptyList(),
)

data class SharedWeatherCacheRead(val envelope: SharedWeatherCacheEnvelope, val writable: Boolean)

data class ProjectedWeather(
    val requestKey: String?,
    val locationLabel: String?,
    val weatherCode: Int?,
    val temperatureCelsius: Double?,
    val updatedAtMillis: Long,
    val lastAttemptAtMillis: Long = 0L,
    val refreshing: Boolean,
    val retryPending: Boolean,
    val lastError: String?,
    val forecast: WeatherForecastSnapshot? = null,
    val forecastError: String? = null,
    val forecastAttemptAtMillis: Long = 0L,
    val forecastRetryPending: Boolean = false,
)

internal fun weatherRequestKey(latitude: Double, longitude: Double): String {
    require(latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0)
    val canonical = "open-meteo:v1:forecast|current=temperature_2m,weather_code|timezone=UTC|timeformat=unixtime|lat=${latitude.toString()}|lon=${longitude.toString()}"
    val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { byte -> "%02x".format(byte) }
}

internal fun weatherForecastRequestKey(latitude: Double, longitude: Double): String {
    require(latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0)
    val canonical = "open-meteo:v1:forecast|hourly=temperature_2m,weather_code,precipitation_probability|daily=temperature_2m_max,temperature_2m_min,weather_code|hours=24|days=7|timezone=auto|timeformat=unixtime|temperature=celsius|lat=${latitude.toString()}|lon=${longitude.toString()}"
    return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

internal fun decodeSharedWeatherCache(raw: String?): SharedWeatherCacheRead {
    if (raw == null) return SharedWeatherCacheRead(SharedWeatherCacheEnvelope(), true)
    if (raw.toByteArray(Charsets.UTF_8).size > MAX_SHARED_WEATHER_CACHE_BYTES) return SharedWeatherCacheRead(SharedWeatherCacheEnvelope(), false)
    if (raw.isBlank()) return SharedWeatherCacheRead(SharedWeatherCacheEnvelope(), true)
    val envelope = runCatching { weatherCacheJson.decodeFromString<SharedWeatherCacheEnvelope>(raw) }.getOrNull()
        ?: return SharedWeatherCacheRead(SharedWeatherCacheEnvelope(), false)
    if (!isValidSharedWeatherCache(envelope)) return SharedWeatherCacheRead(SharedWeatherCacheEnvelope(), false)
    return SharedWeatherCacheRead(envelope, true)
}

internal fun encodeSharedWeatherCache(envelope: SharedWeatherCacheEnvelope): String? {
    if (!isValidSharedWeatherCache(envelope)) return null
    return runCatching { weatherCacheJson.encodeToString(envelope) }.getOrNull()
        ?.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_SHARED_WEATHER_CACHE_BYTES }
}

internal fun isValidSharedWeatherCache(envelope: SharedWeatherCacheEnvelope): Boolean {
    if (envelope.schemaVersion != SHARED_WEATHER_CACHE_SCHEMA || envelope.results.size > MAX_SHARED_WEATHER_RESULTS ||
        envelope.bindings.size > MAX_SHARED_WEATHER_BINDINGS || envelope.results.map { it.requestKey }.distinct().size != envelope.results.size ||
        envelope.bindings.map { Triple(it.appWidgetId, it.incarnation, it.configRevision) }.distinct().size != envelope.bindings.size) return false
    if (envelope.results.any { record ->
            !isOpaqueWeatherKey(record.requestKey) || record.validAtMillis < 0L || record.fetchedAtMillis < 0L ||
                record.lastAttemptAtMillis < 0L ||
                record.refreshGeneration?.let { it < 0L } == true ||
                (record.temperatureCelsius != null && (!record.temperatureCelsius.isFinite() || record.temperatureCelsius !in -100.0..100.0)) ||
                (record.code != null && record.code !in 0..99) ||
                (record.code == null) != (record.temperatureCelsius == null) ||
                (record.forecast != null && (!isValidWeatherForecast(record.forecast) ||
                    record.fetchedAtMillis != record.forecast.fetchedAtMillis)) ||
                (record.lastError != null && safeStoredWeatherError(record.lastError) != record.lastError)
        }) return false
    return envelope.bindings.all { binding ->
        (binding.appWidgetId == null || binding.appWidgetId > 0) &&
            (binding.incarnation == null || binding.incarnation.length in 8..64) &&
            binding.configRevision >= 0L && (binding.requestKey == null || isOpaqueWeatherKey(binding.requestKey)) &&
            (binding.forecastRequestKey == null || isOpaqueWeatherKey(binding.forecastRequestKey)) &&
            (binding.locationLabel == null || binding.locationLabel.length <= 256 && binding.locationLabel.none(Char::isISOControl)) &&
            (binding.unresolvedError == null || safeStoredWeatherError(binding.unresolvedError) == binding.unresolvedError) &&
            (binding.forecastError == null || safeStoredWeatherError(binding.forecastError) == binding.forecastError) &&
            binding.lastAttemptAtMillis >= 0L &&
            (binding.refreshGeneration == null || binding.refreshGeneration >= 0L)
    }
}

internal fun projectSharedWeather(
    envelope: SharedWeatherCacheEnvelope,
    appWidgetId: Int?,
    incarnation: String?,
    revision: Long,
    nowMillis: Long = System.currentTimeMillis(),
    effectiveSettingsFingerprint: String? = null,
): ProjectedWeather? {
    val binding = envelope.bindings.firstOrNull {
        it.appWidgetId == appWidgetId && it.incarnation == incarnation &&
            if (it.effectiveSettingsFingerprint != null && effectiveSettingsFingerprint != null) {
                it.effectiveSettingsFingerprint == effectiveSettingsFingerprint
            } else it.configRevision == revision
    } ?: return null
    val result = binding.requestKey?.let { key -> envelope.results.firstOrNull { it.requestKey == key } }
    val forecastResult = binding.forecastRequestKey?.let { key -> envelope.results.firstOrNull { it.requestKey == key } }
    val fresh = result != null && result.fetchedAtMillis > 0L && result.fetchedAtMillis <= nowMillis &&
        nowMillis - result.fetchedAtMillis <= SHARED_WEATHER_TTL_MILLIS
    return ProjectedWeather(
        requestKey = binding.requestKey,
        locationLabel = binding.locationLabel,
        weatherCode = result?.code.takeIf { fresh },
        temperatureCelsius = result?.temperatureCelsius.takeIf { fresh },
        updatedAtMillis = result?.fetchedAtMillis?.takeIf { fresh } ?: 0L,
        lastAttemptAtMillis = result?.lastAttemptAtMillis?.takeIf { it > 0L }
            ?: result?.fetchedAtMillis?.takeIf { it > 0L }
            ?: binding.lastAttemptAtMillis.takeIf { it > 0L } ?: 0L,
        refreshing = binding.refreshing || result?.refreshing == true,
        retryPending = binding.retryPending || result?.retryPending == true,
        lastError = binding.unresolvedError ?: result?.lastError,
        forecast = forecastResult?.forecast?.takeIf { it.fetchedAtMillis > 0L && it.fetchedAtMillis <= nowMillis &&
            nowMillis - it.fetchedAtMillis <= SHARED_FORECAST_TTL_MILLIS },
        forecastError = binding.forecastError ?: forecastResult?.lastError,
        forecastAttemptAtMillis = forecastResult?.forecastAttemptAtMillis ?: 0L,
        forecastRetryPending = forecastResult?.forecastRetryPending == true,
    )
}

internal fun boundSharedWeatherCache(envelope: SharedWeatherCacheEnvelope): SharedWeatherCacheEnvelope {
    val bindings = envelope.bindings.distinctBy { Triple(it.appWidgetId, it.incarnation, it.configRevision) }
        .takeLast(MAX_SHARED_WEATHER_BINDINGS)
    val referenced = bindings.flatMapTo(mutableSetOf()) { listOfNotNull(it.requestKey, it.forecastRequestKey) }
    var results = envelope.results.distinctBy { it.requestKey }
        .sortedWith(compareByDescending<SharedWeatherResultRecord> { it.requestKey in referenced }.thenByDescending { it.fetchedAtMillis })
        .take(MAX_SHARED_WEATHER_RESULTS)
    var candidate = SharedWeatherCacheEnvelope(results = results, bindings = bindings)
    while (results.isNotEmpty() && encodeSharedWeatherCache(candidate) == null) {
        results = results.dropLast(1)
        candidate = SharedWeatherCacheEnvelope(results = results, bindings = bindings)
    }
    return candidate
}

private fun isOpaqueWeatherKey(value: String): Boolean = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
private val weatherCacheJson = Json { encodeDefaults = true; ignoreUnknownKeys = false }
internal const val SHARED_WEATHER_CACHE_SCHEMA = 1
internal const val MAX_SHARED_WEATHER_RESULTS = 130
internal const val MAX_SHARED_WEATHER_BINDINGS = 65
internal const val MAX_SHARED_WEATHER_CACHE_BYTES = 512 * 1024
internal const val SHARED_WEATHER_TTL_MILLIS = 2 * 60 * 60 * 1_000L
internal const val SHARED_FORECAST_TTL_MILLIS = 3 * 60 * 60 * 1_000L
