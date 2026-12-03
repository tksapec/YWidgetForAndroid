package com.tksapec.ywidget.data

import java.nio.charset.StandardCharsets
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun safeStoredRainAlertError(value: String?): String? = when {
    value == null -> null
    value == "Yahoo Client ID未設定" -> value
    value == "雨予報用の位置情報を取得できません" -> value
    SAFE_RAIN_HTTP_STATUS.matches(value) -> value
    value == "雨予報データ形式エラー" -> value
    value == "雨予報通信タイムアウト" -> value
    value == "雨予報サーバーに接続できません" -> value
    value == "雨予報通信エラー" -> value
    else -> "雨予報取得失敗"
}

internal fun safeStoredNewsError(value: String?): String? = when (value) {
    null -> null
    PARTIAL_NEWS_ERROR_MESSAGE -> value
    else -> "ニュース取得失敗"
}

internal fun safeStoredWeatherError(value: String?): String? =
    value?.let { userFacingWeatherErrorMessage(IllegalStateException(it)) }

internal fun safeStoredWidgetUpdateError(value: String?): String? =
    value?.let { "ウィジェット更新失敗" }

private val SAFE_RAIN_HTTP_STATUS = Regex("雨予報HTTP [1-5][0-9]{2}")

internal data class PersistedNewsCache(
    val items: List<NewsItem>,
    val encodedJson: String,
)

internal fun preparePersistedNewsCache(news: List<NewsItem>, json: Json): PersistedNewsCache? {
    val candidates = sanitizeNewsItems(news)
    if (candidates.isEmpty()) return null

    var low = 1
    var high = candidates.size
    while (low < high) {
        val middle = low + (high - low + 1) / 2
        if (encodeNews(candidates, middle, json).toByteArray(StandardCharsets.UTF_8).size <= MAX_PERSISTED_NEWS_JSON_BYTES) {
            low = middle
        } else {
            high = middle - 1
        }
    }
    val encoded = encodeNews(candidates, low, json)
    if (encoded.toByteArray(StandardCharsets.UTF_8).size > MAX_PERSISTED_NEWS_JSON_BYTES) return null
    return PersistedNewsCache(candidates.take(low), encoded)
}

internal fun decodePersistedNewsCache(encodedJson: String, json: Json): List<NewsItem>? {
    if (encodedJson.isBlank() || encodedJson.length > MAX_PERSISTED_NEWS_JSON_BYTES) return null
    if (encodedJson.toByteArray(StandardCharsets.UTF_8).size > MAX_PERSISTED_NEWS_JSON_BYTES) return null
    val decoded = runCatching { json.decodeFromString<List<NewsItem>>(encodedJson) }.getOrNull() ?: return null
    val sanitized = sanitizeNewsItems(decoded)
    return sanitized.takeIf { it.isNotEmpty() }
}

private fun encodeNews(news: List<NewsItem>, count: Int, json: Json): String =
    json.encodeToString(news.take(count))

internal fun sanitizeNewsItems(news: List<NewsItem>): List<NewsItem> = news.asSequence()
    .filter { item ->
        item.title.isNotBlank() && item.title.length <= MAX_PERSISTED_NEWS_TITLE_CHARS &&
            item.url.length <= MAX_PERSISTED_NEWS_URL_CHARS && isAllowedExternalUrl(item.url)
    }
    .take(MAX_PERSISTED_NEWS_ITEMS)
    .toList()

internal fun preparePersistedLauncherSlots(
    slots: List<LauncherAppSlot>,
    json: Json,
): String? {
    val normalized = normalizeLauncherAppSlots(slots)
    if (normalized.any { slot ->
            val app = slot.app ?: return@any false
            app.displayName.length > MAX_PERSISTED_LAUNCHER_TEXT_CHARS ||
                app.packageName.length > MAX_PERSISTED_LAUNCHER_TEXT_CHARS ||
                app.displayName.any(Char::isISOControl) || app.packageName.any(Char::isISOControl)
        }
    ) return null
    return json.encodeToString(normalized).takeIf { it.length <= MAX_PERSISTED_LAUNCHER_JSON_CHARS }
}

internal fun WidgetSettings.sanitizePersistedValues(): WidgetSettings {
    val safeNews = sanitizeNewsItems(news)
    val fixedCoordinatesValid = fixedLatitude?.isFinite() == true && fixedLatitude in -90.0..90.0 &&
        fixedLongitude?.isFinite() == true && fixedLongitude in -180.0..180.0
    val currentCoordinatesValid = lastCurrentLatitude?.isFinite() == true && lastCurrentLatitude in -90.0..90.0 &&
        lastCurrentLongitude?.isFinite() == true && lastCurrentLongitude in -180.0..180.0
    val weatherCacheValid = weatherCode != null && temperatureCelsius?.isFinite() == true
    val rainAlertRainfallValid = rainAlertRainfallMmPerHour?.let {
        it.isFinite() && it >= 0.0
    } ?: (rainAlertLevel == RainAlertLevel.None)
    val rainAlertValuesValid = rainAlertRainfallValid && (
        rainAlertLevel == RainAlertLevel.None ||
            (rainAlertRainfallMmPerHour!! >= RAIN_ALERT_THRESHOLD_MM_PER_HOUR &&
                (rainAlertRainAtMillis != null || rainAlertMinutesUntilRain != null) &&
                (rainAlertLevel != RainAlertLevel.Raining || rainAlertRainAtMillis != null))
        )
    val safeRainAlertLevel = rainAlertLevel.takeIf { rainAlertValuesValid } ?: RainAlertLevel.None
    return copy(
        news = safeNews,
        newsUpdatedAtMillis = newsUpdatedAtMillis.takeIf { safeNews.isNotEmpty() } ?: 0L,
        fixedLatitude = fixedLatitude.takeIf { fixedCoordinatesValid },
        fixedLongitude = fixedLongitude.takeIf { fixedCoordinatesValid },
        lastCurrentLatitude = lastCurrentLatitude.takeIf { currentCoordinatesValid },
        lastCurrentLongitude = lastCurrentLongitude.takeIf { currentCoordinatesValid },
        temperatureCelsius = temperatureCelsius?.takeIf { it.isFinite() },
        weatherUpdatedAtMillis = weatherUpdatedAtMillis.takeIf {
            !weatherEnabled || weatherLocationMode == WeatherLocationMode.Disabled || weatherCacheValid
        } ?: 0L,
        rainAlertLevel = safeRainAlertLevel,
        rainAlertMinutesUntilRain = rainAlertMinutesUntilRain.takeIf {
            rainAlertValuesValid && safeRainAlertLevel != RainAlertLevel.None
        },
        rainAlertRainAtMillis = rainAlertRainAtMillis.takeIf {
            rainAlertValuesValid && safeRainAlertLevel != RainAlertLevel.None
        },
        rainAlertRainfallMmPerHour = rainAlertRainfallMmPerHour.takeIf {
            rainAlertValuesValid && safeRainAlertLevel != RainAlertLevel.None
        },
        rainAlertNearbyOnly = rainAlertNearbyOnly && safeRainAlertLevel != RainAlertLevel.None,
        rainAlertUpdatedAtMillis = rainAlertUpdatedAtMillis.takeIf { rainAlertValuesValid } ?: 0L,
    )
}

internal const val MAX_PERSISTED_NEWS_ITEMS = 200
internal const val MAX_PERSISTED_NEWS_JSON_BYTES = 5 * 1024 * 1024
internal const val MAX_PERSISTED_LAUNCHER_JSON_CHARS = 32 * 1024
private const val MAX_PERSISTED_LAUNCHER_TEXT_CHARS = 256
private const val MAX_PERSISTED_NEWS_TITLE_CHARS = 16 * 1024
private const val MAX_PERSISTED_NEWS_URL_CHARS = 4 * 1024
