package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.WEATHER_CODE_ERROR_MESSAGE
import com.tksapec.ywidget.data.WEATHER_DATA_FORMAT_ERROR_MESSAGE
import com.tksapec.ywidget.data.WEATHER_TEMPERATURE_ERROR_MESSAGE
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class CurrentWeather(
    val code: Int,
    val temperatureCelsius: Double,
    val validAtMillis: Long,
)

class WeatherClient(
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun fetch(latitude: Double, longitude: Double): CurrentWeather {
        val encodedLatitude = URLEncoder.encode(latitude.toString(), "UTF-8")
        val encodedLongitude = URLEncoder.encode(longitude.toString(), "UTF-8")
        require(latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0) {
            "Weather coordinates are invalid"
        }
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$encodedLatitude" +
            "&longitude=$encodedLongitude" +
            "&current=temperature_2m,weather_code" +
            "&timezone=UTC&timeformat=unixtime"

        return executeHttpRequest(URL(url), MAX_WEATHER_BYTES, connectionFactory).use { response ->
            if (response.responseCode !in 200..299) throw WeatherHttpException(response.responseCode)
            val body = try { response.openBody().bufferedReader(Charsets.UTF_8).use { it.readText() } }
            catch (_: ResponseTooLargeException) { throw WeatherResponseTooLargeException() }
            catch (_: HttpProtocolException) { throw WeatherDataException("Weather response encoding or compression is invalid") }
            catch (_: java.util.zip.ZipException) { throw WeatherDataException("Weather response compression is invalid") }
            parseCurrentWeather(body, clockMillis())
        }
    }

    internal fun parseCurrentWeather(body: String, nowMillis: Long = clockMillis()): CurrentWeather {
        val root = try {
            checkJsonComplexity(body, maxDepth = 16, maxElements = 256)
            json.parseToJsonElement(body).jsonObject
        } catch (_: Exception) {
            throw WeatherDataException(WEATHER_DATA_FORMAT_ERROR_MESSAGE)
        }
        val current = root["current"]
            ?.let { element ->
                try {
                    element.jsonObject
                } catch (_: Exception) {
                    null
                }
            }
            ?: throw WeatherDataException(WEATHER_DATA_FORMAT_ERROR_MESSAGE)
        val code = current["weather_code"]
            ?.let { element ->
                try {
                    element.jsonPrimitive.intOrNull
                } catch (_: Exception) {
                    null
                }
            }
            ?: throw WeatherDataException(WEATHER_CODE_ERROR_MESSAGE)
        val temperature = current["temperature_2m"]
            ?.let { element ->
                try {
                    element.jsonPrimitive.doubleOrNull
                } catch (_: Exception) {
                    null
                }
            }
            ?: throw WeatherDataException(WEATHER_TEMPERATURE_ERROR_MESSAGE)
        if (!temperature.isFinite()) throw WeatherDataException(WEATHER_TEMPERATURE_ERROR_MESSAGE)
        if (temperature < Int.MIN_VALUE.toDouble() || temperature > Int.MAX_VALUE.toDouble()) {
            throw WeatherDataException(WEATHER_TEMPERATURE_ERROR_MESSAGE)
        }
        val timeSeconds = current["time"]?.let { element ->
            try { element.jsonPrimitive.content.toLongOrNull() } catch (_: Exception) { null }
        } ?: throw WeatherDataException("Weather current time is invalid")
        val validAtMillis = try { Math.multiplyExact(timeSeconds, 1_000L) }
        catch (_: ArithmeticException) { throw WeatherDataException("Weather current time is invalid") }
        if (validAtMillis < nowMillis - MAX_WEATHER_AGE_MILLIS || validAtMillis > nowMillis + MAX_WEATHER_FUTURE_SKEW_MILLIS) {
            throw WeatherDataException("Weather current time is outside the accepted range")
        }
        return CurrentWeather(
            code = code,
            temperatureCelsius = temperature,
            validAtMillis = validAtMillis,
        )
    }

    companion object {
        private const val MAX_WEATHER_BYTES = 256L * 1024
        private const val MAX_WEATHER_AGE_MILLIS = 30 * 60 * 1_000L
        private const val MAX_WEATHER_FUTURE_SKEW_MILLIS = 5 * 60 * 1_000L
    }
}

class WeatherHttpException(val responseCode: Int) : java.io.IOException("Weather HTTP $responseCode")
open class WeatherDataException(message: String) : RuntimeException(message)
class WeatherResponseTooLargeException : WeatherDataException("Weather response exceeded its size limit")
