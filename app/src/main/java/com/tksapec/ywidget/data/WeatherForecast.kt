package com.tksapec.ywidget.data

import kotlinx.serialization.Serializable

@Serializable
data class ForecastHour(
    val validAtMillis: Long,
    val temperatureCelsius: Double? = null,
    val weatherCode: Int? = null,
    val precipitationProbabilityPercent: Int? = null,
)

@Serializable
data class ForecastDay(
    val validAtMillis: Long,
    val minimumCelsius: Double? = null,
    val maximumCelsius: Double? = null,
    val weatherCode: Int? = null,
)

@Serializable
data class WeatherForecastSnapshot(
    val fetchedAtMillis: Long,
    val timezone: String,
    val hourly: List<ForecastHour>,
    val daily: List<ForecastDay>,
)

internal const val MAX_FORECAST_HOURS = 24
internal const val MAX_FORECAST_DAYS = 7
internal const val MAX_FORECAST_CACHE_BYTES = 128 * 1024

internal fun isValidWeatherForecast(value: WeatherForecastSnapshot): Boolean =
    value.fetchedAtMillis > 0L && value.timezone.length in 1..64 && value.timezone.none(Char::isISOControl) &&
        runCatching { java.time.ZoneId.of(value.timezone) }.isSuccess &&
        value.hourly.size <= MAX_FORECAST_HOURS && value.daily.size <= MAX_FORECAST_DAYS &&
        value.hourly.zipWithNext().all { (a, b) -> b.validAtMillis > a.validAtMillis } &&
        value.daily.zipWithNext().all { (a, b) -> b.validAtMillis > a.validAtMillis } &&
        value.hourly.all { point -> point.validAtMillis > 0L &&
            (point.temperatureCelsius == null || point.temperatureCelsius.isFinite() && point.temperatureCelsius in -100.0..70.0) &&
            (point.weatherCode == null || point.weatherCode in 0..99) &&
            (point.precipitationProbabilityPercent == null || point.precipitationProbabilityPercent in 0..100)
        } && value.daily.all { point -> point.validAtMillis > 0L &&
            (point.minimumCelsius == null || point.minimumCelsius.isFinite() && point.minimumCelsius in -100.0..70.0) &&
            (point.maximumCelsius == null || point.maximumCelsius.isFinite() && point.maximumCelsius in -100.0..70.0) &&
            (point.minimumCelsius == null || point.maximumCelsius == null || point.minimumCelsius <= point.maximumCelsius) &&
            (point.weatherCode == null || point.weatherCode in 0..99)
        }
