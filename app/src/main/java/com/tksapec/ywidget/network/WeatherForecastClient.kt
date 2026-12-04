package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.ForecastDay
import com.tksapec.ywidget.data.ForecastHour
import com.tksapec.ywidget.data.WeatherForecastSnapshot
import com.tksapec.ywidget.data.isValidWeatherForecast
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Optional Open-Meteo hourly and daily request. Called only for forecast-enabled owners. */
class WeatherForecastClient(
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun fetch(latitude: Double, longitude: Double): WeatherForecastSnapshot {
        require(latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0)
        val url = URL("https://api.open-meteo.com/v1/forecast" +
            "?latitude=$latitude&longitude=$longitude" +
            "&hourly=temperature_2m,weather_code,precipitation_probability" +
            "&daily=temperature_2m_max,temperature_2m_min,weather_code" +
            "&forecast_hours=24&forecast_days=7&timezone=auto&timeformat=unixtime&temperature_unit=celsius")
        return executeHttpRequest(url, MAX_BYTES, connectionFactory).use { response ->
            if (response.responseCode !in 200..299) throw WeatherHttpException(response.responseCode)
            val body = try { response.openBody().bufferedReader(Charsets.UTF_8).use { it.readText() } }
            catch (_: ResponseTooLargeException) { throw WeatherResponseTooLargeException() }
            catch (_: HttpProtocolException) { throw WeatherDataException("Weather response encoding or compression is invalid") }
            parse(body, clockMillis())
        }
    }

    internal fun parse(body: String, nowMillis: Long = clockMillis()): WeatherForecastSnapshot {
        val root = try {
            checkJsonComplexity(body, maxDepth = 16, maxElements = 2_048)
            json.parseToJsonElement(body).jsonObject
        } catch (_: Exception) { throw WeatherDataException("Weather forecast data is invalid") }
        val zone = root["timezone"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.takeIf { it.length in 1..64 && it.none(Char::isISOControl) }
            ?: throw WeatherDataException("Weather forecast timezone is invalid")
        val hourly = root["hourly"]?.jsonObject ?: throw WeatherDataException("Weather hourly data is missing")
        val hourTimes = longArray(hourly["time"], MAX_HOURS) ?: throw WeatherDataException("Weather hourly times are invalid")
        val temperatures = doubleArray(hourly["temperature_2m"], MAX_HOURS)
        val codes = intArray(hourly["weather_code"], MAX_HOURS)
        val probabilities = intArray(hourly["precipitation_probability"], MAX_HOURS)
        if (hourTimes.isEmpty()) throw WeatherDataException("Weather hourly times are empty")
        listOf(temperatures, codes, probabilities).filterNotNull().forEach {
            if (it.size != hourTimes.size) throw WeatherDataException("Weather hourly fields do not align")
        }
        if (hourTimes.zipWithNext().any { (a, b) -> b <= a } ||
            hourTimes.any { seconds -> secondsToMillis(seconds) !in (nowMillis - 2 * 3_600_000L)..(nowMillis + 26 * 3_600_000L) }) {
            throw WeatherDataException("Weather hourly times are outside the accepted range")
        }
        val hours = hourTimes.indices.map { index ->
            ForecastHour(
                validAtMillis = secondsToMillis(hourTimes[index]),
                temperatureCelsius = temperatures?.getOrNull(index)?.takeIf { it in -100.0..70.0 },
                weatherCode = codes?.getOrNull(index)?.takeIf { it in 0..99 },
                precipitationProbabilityPercent = probabilities?.getOrNull(index)?.takeIf { it in 0..100 },
            )
        }
        val daily = root["daily"]?.jsonObject ?: throw WeatherDataException("Weather daily data is missing")
        val dayTimes = longArray(daily["time"], MAX_DAYS) ?: throw WeatherDataException("Weather daily times are invalid")
        val min = doubleArray(daily["temperature_2m_min"], MAX_DAYS)
        val max = doubleArray(daily["temperature_2m_max"], MAX_DAYS)
        val dayCodes = intArray(daily["weather_code"], MAX_DAYS)
        if (dayTimes.isEmpty()) throw WeatherDataException("Weather daily times are empty")
        listOf(min, max, dayCodes).filterNotNull().forEach {
            if (it.size != dayTimes.size) throw WeatherDataException("Weather daily fields do not align")
        }
        if (dayTimes.zipWithNext().any { (a, b) -> b <= a } ||
            dayTimes.any { seconds -> secondsToMillis(seconds) !in (nowMillis - 2 * 86_400_000L)..(nowMillis + 8 * 86_400_000L) }) {
            throw WeatherDataException("Weather daily times are outside the accepted range")
        }
        val days = dayTimes.indices.map { index ->
            ForecastDay(
                validAtMillis = secondsToMillis(dayTimes[index]),
                minimumCelsius = min?.getOrNull(index)?.takeIf { it in -100.0..70.0 },
                maximumCelsius = max?.getOrNull(index)?.takeIf { it in -100.0..70.0 },
                weatherCode = dayCodes?.getOrNull(index)?.takeIf { it in 0..99 },
            )
        }
        val snapshot = WeatherForecastSnapshot(nowMillis, zone, hours, days)
        val hasUsableHourlyValue = hours.any { it.temperatureCelsius != null || it.weatherCode != null || it.precipitationProbabilityPercent != null }
        val hasUsableDailyValue = days.any { it.minimumCelsius != null || it.maximumCelsius != null || it.weatherCode != null }
        if (!isValidWeatherForecast(snapshot) || !hasUsableHourlyValue || !hasUsableDailyValue)
            throw WeatherDataException("Weather forecast values are outside the accepted range")
        return snapshot
    }

    private fun longArray(value: kotlinx.serialization.json.JsonElement?, limit: Int): List<Long>? = runCatching {
        value!!.jsonArray.also { require(it.size in 1..limit) }.map { it.jsonPrimitive.content.toLong() }
    }.getOrNull()

    private fun doubleArray(value: kotlinx.serialization.json.JsonElement?, limit: Int): List<Double?>? = if (value == null) null else runCatching {
        value.jsonArray.also { require(it.size in 1..limit) }.map { it.jsonPrimitive.doubleOrNull }
    }.getOrNull()

    private fun intArray(value: kotlinx.serialization.json.JsonElement?, limit: Int): List<Int?>? = if (value == null) null else runCatching {
        value.jsonArray.also { require(it.size in 1..limit) }.map { it.jsonPrimitive.intOrNull }
    }.getOrNull()

    private fun secondsToMillis(seconds: Long): Long = try { Math.multiplyExact(seconds, 1_000L) }
    catch (_: ArithmeticException) { throw WeatherDataException("Weather forecast timestamp is invalid") }

    private companion object {
        const val MAX_BYTES = 256L * 1024
        const val MAX_HOURS = 24
        const val MAX_DAYS = 7
    }
}
