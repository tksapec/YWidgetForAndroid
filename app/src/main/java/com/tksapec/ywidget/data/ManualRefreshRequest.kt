package com.tksapec.ywidget.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ManualRefreshRequest(
    val requestId: String,
    val appWidgetId: Int?,
    val incarnation: String?,
    val configRevision: Long,
    val categoryNames: List<String>,
    val weather: Boolean,
    val rainAlert: Boolean,
    val force: Boolean,
    val createdAtMillis: Long,
    val claimedGeneration: Long? = null,
    val rainScopeToken: String? = null,
    val rainAlertScheduled: Boolean = false,
    val weatherSettingsFingerprint: String? = null,
)

@Serializable
data class ManualRefreshRequestEnvelope(
    val schemaVersion: Int = MANUAL_REFRESH_QUEUE_SCHEMA,
    val requests: List<ManualRefreshRequest> = emptyList(),
)

data class ManualRefreshRequestRead(
    val envelope: ManualRefreshRequestEnvelope,
    val writable: Boolean,
)

internal fun decodeManualRefreshRequests(raw: String?): ManualRefreshRequestRead {
    if (raw == null) return ManualRefreshRequestRead(ManualRefreshRequestEnvelope(), true)
    if (raw.toByteArray(Charsets.UTF_8).size > MAX_MANUAL_REFRESH_QUEUE_BYTES) {
        return ManualRefreshRequestRead(ManualRefreshRequestEnvelope(), false)
    }
    if (raw.isBlank()) return ManualRefreshRequestRead(ManualRefreshRequestEnvelope(), true)
    val envelope = runCatching { queueJson.decodeFromString<ManualRefreshRequestEnvelope>(raw) }.getOrNull()
        ?: return ManualRefreshRequestRead(ManualRefreshRequestEnvelope(), false)
    if (envelope.schemaVersion != MANUAL_REFRESH_QUEUE_SCHEMA || envelope.requests.size > MAX_MANUAL_REFRESH_REQUESTS ||
        envelope.requests.map { it.requestId }.distinct().size != envelope.requests.size ||
        envelope.requests.any { !isValidManualRefreshRequest(it) }) {
        return ManualRefreshRequestRead(ManualRefreshRequestEnvelope(), false)
    }
    return ManualRefreshRequestRead(envelope, true)
}

internal fun encodeManualRefreshRequests(envelope: ManualRefreshRequestEnvelope): String? {
    if (envelope.schemaVersion != MANUAL_REFRESH_QUEUE_SCHEMA || envelope.requests.size > MAX_MANUAL_REFRESH_REQUESTS ||
        envelope.requests.map { it.requestId }.distinct().size != envelope.requests.size ||
        envelope.requests.any { !isValidManualRefreshRequest(it) }) return null
    return runCatching { queueJson.encodeToString(envelope) }.getOrNull()
        ?.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_MANUAL_REFRESH_QUEUE_BYTES }
}

private fun isValidManualRefreshRequest(request: ManualRefreshRequest): Boolean =
    request.requestId.length in 8..64 &&
        (request.appWidgetId == null || request.appWidgetId > 0) &&
        (request.incarnation == null || request.incarnation.length in 8..64) &&
        request.configRevision >= 0L &&
        request.categoryNames.size <= NewsCategory.entries.size &&
        request.categoryNames.distinct().size == request.categoryNames.size &&
        request.categoryNames.all { name -> NewsCategory.entries.any { it.name == name } } &&
        request.createdAtMillis >= 0L &&
        (request.claimedGeneration == null || request.claimedGeneration >= 0L) &&
        (request.rainScopeToken == null || request.rainScopeToken.length in 1..128 && request.rainAlert) &&
        (!request.rainAlertScheduled || request.rainAlert) &&
        (request.weatherSettingsFingerprint == null || request.weatherSettingsFingerprint.length in 1..256 && request.weather) &&
        (request.categoryNames.isNotEmpty() || request.weather || request.rainAlert)

private val queueJson = Json { encodeDefaults = true; ignoreUnknownKeys = false }
internal const val MANUAL_REFRESH_QUEUE_SCHEMA = 1
internal const val MAX_MANUAL_REFRESH_REQUESTS = 64
internal const val MAX_MANUAL_REFRESH_QUEUE_BYTES = 128 * 1024
