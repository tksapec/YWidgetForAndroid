package com.tksapec.ywidget.data

internal fun WidgetSettings.sanitizePersistedValues(): WidgetSettings {
    val safeNews = news.asSequence()
        .take(MAX_PERSISTED_NEWS_ITEMS)
        .filter { item ->
            item.title.isNotBlank() && item.title.length <= MAX_PERSISTED_NEWS_TITLE_CHARS &&
                item.url.length <= MAX_PERSISTED_NEWS_URL_CHARS && isAllowedExternalUrl(item.url)
        }
        .toList()
    val fixedCoordinatesValid = fixedLatitude?.isFinite() == true && fixedLatitude in -90.0..90.0 &&
        fixedLongitude?.isFinite() == true && fixedLongitude in -180.0..180.0
    val currentCoordinatesValid = lastCurrentLatitude?.isFinite() == true && lastCurrentLatitude in -90.0..90.0 &&
        lastCurrentLongitude?.isFinite() == true && lastCurrentLongitude in -180.0..180.0
    return copy(
        news = safeNews,
        fixedLatitude = fixedLatitude.takeIf { fixedCoordinatesValid },
        fixedLongitude = fixedLongitude.takeIf { fixedCoordinatesValid },
        lastCurrentLatitude = lastCurrentLatitude.takeIf { currentCoordinatesValid },
        lastCurrentLongitude = lastCurrentLongitude.takeIf { currentCoordinatesValid },
        temperatureCelsius = temperatureCelsius?.takeIf { it.isFinite() },
        rainAlertRainfallMmPerHour = rainAlertRainfallMmPerHour?.takeIf { it.isFinite() && it >= 0.0 },
    )
}

internal const val MAX_PERSISTED_NEWS_ITEMS = 200
internal const val MAX_PERSISTED_NEWS_JSON_CHARS = 5 * 1024 * 1024
private const val MAX_PERSISTED_NEWS_TITLE_CHARS = 16 * 1024
private const val MAX_PERSISTED_NEWS_URL_CHARS = 4 * 1024
