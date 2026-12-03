package com.tksapec.ywidget.data

import java.net.URI

internal const val CURRENT_LOCATION_CACHE_MAX_AGE_MILLIS: Long = 30 * 60 * 1_000L
internal const val REFRESH_GENERATION_INPUT_KEY: String = "refresh_generation"
internal const val MAX_REFRESH_ATTEMPTS: Int = 3
internal const val REFRESH_RETRY_TARGETS_KEY: String = "refresh_retry_targets"

internal fun normalizeUpdateIntervalMinutes(value: Long): Long {
    val bounded = value.coerceIn(10L, 60L)
    return listOf(10L, 15L, 30L, 60L).minBy { kotlin.math.abs(it - bounded) }
}

internal data class RefreshRetryTargets(
    val newsCategories: Set<NewsCategory> = emptySet(),
    val weather: Boolean = false,
)

internal fun encodeRefreshRetryTargets(targets: RefreshRetryTargets): String? {
    val categories = NewsCategory.entries.filter { it in targets.newsCategories }.joinToString(",") { it.name }
    if (categories.isEmpty() && !targets.weather) return null
    return "v1|$categories|${if (targets.weather) 1 else 0}"
}

internal fun decodeRefreshRetryTargets(value: String?): RefreshRetryTargets {
    if (value.isNullOrBlank()) return RefreshRetryTargets()
    val parts = value.split('|', limit = 3)
    if (parts.size != 3 || parts[0] != "v1" || parts[2] !in setOf("0", "1")) {
        return RefreshRetryTargets()
    }
    val categories = parts[1].split(',')
        .mapNotNull { name -> NewsCategory.entries.firstOrNull { it.name == name } }
        .toSet()
    return RefreshRetryTargets(categories, parts[2] == "1")
}

internal fun refreshGenerationMatches(currentGeneration: Long, expectedGeneration: Long): Boolean {
    return currentGeneration == expectedGeneration
}

internal fun resolveWorkerRefreshGeneration(
    inputGeneration: Long?,
    currentGeneration: Long,
): Long? {
    if (inputGeneration != null) return inputGeneration
    return 0L.takeIf { currentGeneration == 0L }
}

internal fun isTimestampFresh(timestampMillis: Long, nowMillis: Long, maxAgeMillis: Long): Boolean {
    if (timestampMillis <= 0L || maxAgeMillis < 0L) return false
    if (timestampMillis > nowMillis) return false
    return nowMillis - timestampMillis <= maxAgeMillis
}

internal fun freshLocationTimestampOrNull(
    locationTimestampMillis: Long,
    nowMillis: Long,
    maxAgeMillis: Long = CURRENT_LOCATION_CACHE_MAX_AGE_MILLIS,
): Long? {
    return locationTimestampMillis.takeIf {
        isTimestampFresh(it, nowMillis, maxAgeMillis)
    }
}

internal fun isRetryableHttpStatus(statusCode: Int): Boolean {
    return statusCode == 408 || statusCode == 429 || statusCode in 500..599
}

internal fun shouldTearDownWidgetWork(placedWidgetCount: Int): Boolean = placedWidgetCount == 0

internal fun shouldRetryTransientFailure(
    retryNeeded: Boolean,
    runAttemptCount: Int,
    maxAttempts: Int = MAX_REFRESH_ATTEMPTS,
): Boolean {
    if (!retryNeeded || maxAttempts <= 1) return false
    return runAttemptCount < maxAttempts - 1
}

internal fun isAllowedExternalUrl(url: String): Boolean {
    val uri = try {
        URI(url)
    } catch (_: Exception) {
        return false
    }
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) return false
    if (uri.rawUserInfo != null || uri.host.any { it.code < 0x21 }) return false
    if (url.any { it.code < 0x20 || it.code == 0x7f }) return false
    if (uri.port !in -1..65535 || uri.port == 0) return false
    return true
}
