package com.tksapec.ywidget.data

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SharedRainRecord(
    val requestKey: String,
    val level: String,
    val minutesUntilRain: Int? = null,
    val rainAtMillis: Long? = null,
    val rainfallMmPerHour: Double? = null,
    val nearbyOnly: Boolean = false,
    val updatedAtMillis: Long = 0L,
    val lastAttemptAtMillis: Long = 0L,
    val lastError: String? = null,
    val retryPending: Boolean = false,
    val refreshing: Boolean = false,
    val refreshGeneration: Long? = null,
)

@Serializable
data class SharedRainBinding(
    val appWidgetId: Int?,
    val incarnation: String?,
    val configRevision: Long,
    val requestKey: String?,
    val effectiveSettingsFingerprint: String? = null,
    val unresolvedError: String? = null,
    val retryPending: Boolean = false,
    val refreshing: Boolean = false,
    val refreshGeneration: Long? = null,
)

@Serializable
data class SharedRainCacheEnvelope(
    val schemaVersion: Int = SHARED_RAIN_CACHE_SCHEMA,
    val records: List<SharedRainRecord> = emptyList(),
    val bindings: List<SharedRainBinding> = emptyList(),
)

data class SharedRainCacheRead(val envelope: SharedRainCacheEnvelope, val writable: Boolean)

data class ProjectedRain(
    val requestKey: String?,
    val level: RainAlertLevel,
    val minutesUntilRain: Int?,
    val rainAtMillis: Long?,
    val rainfallMmPerHour: Double?,
    val nearbyOnly: Boolean,
    val updatedAtMillis: Long,
    val lastError: String?,
    val retryPending: Boolean,
    val refreshing: Boolean,
)

internal fun rainRequestKey(latitude: Double, longitude: Double): String {
    require(latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0)
    val canonical = "yahoo-rain:probe-v1:radius=3km:threshold=0.5mmh:lat=${latitude.toString()}:lon=${longitude.toString()}"
    return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

internal fun decodeSharedRainCache(raw: String?): SharedRainCacheRead {
    if (raw == null) return SharedRainCacheRead(SharedRainCacheEnvelope(), true)
    if (raw.toByteArray(Charsets.UTF_8).size > MAX_SHARED_RAIN_CACHE_BYTES) return SharedRainCacheRead(SharedRainCacheEnvelope(), false)
    if (raw.isBlank()) return SharedRainCacheRead(SharedRainCacheEnvelope(), true)
    val envelope = runCatching { rainCacheJson.decodeFromString<SharedRainCacheEnvelope>(raw) }.getOrNull()
        ?: return SharedRainCacheRead(SharedRainCacheEnvelope(), false)
    if (!isValidSharedRainCache(envelope)) return SharedRainCacheRead(SharedRainCacheEnvelope(), false)
    return SharedRainCacheRead(envelope, true)
}

internal fun encodeSharedRainCache(envelope: SharedRainCacheEnvelope): String? {
    if (!isValidSharedRainCache(envelope)) return null
    return runCatching { rainCacheJson.encodeToString(envelope) }.getOrNull()
        ?.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_SHARED_RAIN_CACHE_BYTES }
}

internal fun isValidSharedRainCache(envelope: SharedRainCacheEnvelope): Boolean {
    if (envelope.schemaVersion != SHARED_RAIN_CACHE_SCHEMA || envelope.records.size > MAX_SHARED_RAIN_RECORDS ||
        envelope.bindings.size > MAX_SHARED_RAIN_BINDINGS || envelope.records.map { it.requestKey }.distinct().size != envelope.records.size ||
        envelope.bindings.map { Triple(it.appWidgetId, it.incarnation, it.configRevision) }.distinct().size != envelope.bindings.size) return false
    if (envelope.records.any { record ->
            !isOpaqueRainKey(record.requestKey) || RainAlertLevel.entries.none { it.name == record.level } ||
                record.updatedAtMillis < 0L || record.lastAttemptAtMillis < 0L || record.minutesUntilRain?.let { it !in 0..180 } == true ||
                record.rainAtMillis?.let { it < 0L } == true ||
                record.rainfallMmPerHour?.let { !it.isFinite() || it !in 0.0..500.0 } == true ||
                record.refreshGeneration?.let { it < 0L } == true ||
                (record.lastError != null && safeStoredRainAlertError(record.lastError) != record.lastError)
        }) return false
    return envelope.bindings.all { binding ->
        (binding.appWidgetId == null || binding.appWidgetId > 0) &&
            (binding.incarnation == null || binding.incarnation.length in 8..64) && binding.configRevision >= 0L &&
            (binding.requestKey == null || isOpaqueRainKey(binding.requestKey)) &&
            (binding.unresolvedError == null || safeStoredRainAlertError(binding.unresolvedError) == binding.unresolvedError) &&
            (binding.refreshGeneration == null || binding.refreshGeneration >= 0L)
    }
}

internal fun projectSharedRain(
    envelope: SharedRainCacheEnvelope,
    appWidgetId: Int?,
    incarnation: String?,
    revision: Long,
    effectiveSettingsFingerprint: String? = null,
): ProjectedRain? {
    val binding = envelope.bindings.firstOrNull {
        it.appWidgetId == appWidgetId && it.incarnation == incarnation &&
            if (it.effectiveSettingsFingerprint != null && effectiveSettingsFingerprint != null) {
                it.effectiveSettingsFingerprint == effectiveSettingsFingerprint
            } else it.configRevision == revision
    } ?: return null
    val result = binding.requestKey?.let { key -> envelope.records.firstOrNull { it.requestKey == key } }
    return ProjectedRain(
        requestKey = binding.requestKey,
        level = RainAlertLevel.fromName(result?.level),
        minutesUntilRain = result?.minutesUntilRain,
        rainAtMillis = result?.rainAtMillis,
        rainfallMmPerHour = result?.rainfallMmPerHour,
        nearbyOnly = result?.nearbyOnly ?: false,
        updatedAtMillis = result?.updatedAtMillis ?: 0L,
        lastError = binding.unresolvedError ?: result?.lastError,
        retryPending = binding.retryPending || result?.retryPending == true,
        refreshing = binding.refreshing || result?.refreshing == true,
    )
}

internal fun boundSharedRainCache(envelope: SharedRainCacheEnvelope): SharedRainCacheEnvelope {
    val bindings = envelope.bindings.distinctBy { Triple(it.appWidgetId, it.incarnation, it.configRevision) }.takeLast(MAX_SHARED_RAIN_BINDINGS)
    val keys = bindings.mapNotNullTo(mutableSetOf()) { it.requestKey }
    val records = envelope.records.distinctBy { it.requestKey }
        .sortedWith(compareByDescending<SharedRainRecord> { it.requestKey in keys }.thenByDescending { it.updatedAtMillis })
        .take(MAX_SHARED_RAIN_RECORDS)
    return SharedRainCacheEnvelope(records = records, bindings = bindings)
}

internal fun expireStaleSharedRainRecords(envelope: SharedRainCacheEnvelope, nowMillis: Long): SharedRainCacheEnvelope =
    envelope.copy(records = envelope.records.map { record ->
        val level = RainAlertLevel.fromName(record.level)
        val expired = level != RainAlertLevel.None && !isEffectiveRainAlertFresh(
            storedLevel = level,
            updatedAtMillis = record.updatedAtMillis,
            rainAtMillis = record.rainAtMillis,
            fallbackMinutesUntilRain = record.minutesUntilRain,
            nowMillis = nowMillis,
        )
        if (expired) record.copy(
            level = RainAlertLevel.None.name,
            minutesUntilRain = null,
            rainAtMillis = null,
            rainfallMmPerHour = null,
            nearbyOnly = false,
        ) else record
    })

private fun isOpaqueRainKey(value: String): Boolean = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
private val rainCacheJson = Json { encodeDefaults = true; ignoreUnknownKeys = false }
internal const val SHARED_RAIN_CACHE_SCHEMA = 1
internal const val MAX_SHARED_RAIN_RECORDS = 65
internal const val MAX_SHARED_RAIN_BINDINGS = 65
internal const val MAX_SHARED_RAIN_CACHE_BYTES = 128 * 1024
