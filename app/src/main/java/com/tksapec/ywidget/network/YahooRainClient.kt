package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.RAIN_CENTER_PROBE_ID
import com.tksapec.ywidget.data.RainObservation
import com.tksapec.ywidget.data.RainObservationType
import com.tksapec.ywidget.data.RainProbePoint
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

open class YahooRainException(message: String) : IOException(message)

class YahooRainHttpException(val responseCode: Int) :
    YahooRainException("Yahoo rain request failed: HTTP $responseCode")

open class YahooRainParseException(message: String, @Suppress("UNUSED_PARAMETER") cause: Throwable? = null) :
    YahooRainException(message)
class YahooRainTransportException : YahooRainException("Yahoo rain request failed")

internal class YahooRainClient(
    private val clientId: String,
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun fetch(points: List<RainProbePoint>): List<RainObservation> {
        val url = buildRequestUrl(points)
        return try {
            executeHttpRequest(URL(url), MAX_YAHOO_BYTES, connectionFactory).use { response ->
                val responseCode = response.responseCode
                if (responseCode !in 200..299) throw YahooRainHttpException(responseCode)
                val body = try { response.openBody().bufferedReader(Charsets.UTF_8).use { it.readText() } }
                catch (_: ResponseTooLargeException) { throw YahooRainResponseTooLargeException() }
                catch (_: HttpProtocolException) { throw YahooRainParseException("Yahoo rain response encoding or compression is invalid") }
                catch (_: java.util.zip.ZipException) { throw YahooRainParseException("Yahoo rain response compression is invalid") }
                parseRainObservations(body, points)
            }
        } catch (error: YahooRainException) {
            throw error
        } catch (_: HttpProtocolException) {
            throw YahooRainParseException("Yahoo rain response compression is invalid")
        } catch (error: IOException) {
            if (error is java.io.InterruptedIOException) throw IOException("Yahoo rain request interrupted or timed out")
            throw YahooRainTransportException()
        }
    }

    internal fun buildRequestUrl(points: List<RainProbePoint>): String {
        require(clientId.isNotBlank()) { "Yahoo Client ID is not configured" }
        require(points.isNotEmpty()) { "At least one rain probe point is required" }
        require(points.size <= 10) { "Yahoo Weather API supports at most 10 coordinates" }

        val encodedClientId = URLEncoder.encode(clientId.trim(), Charsets.UTF_8.name())
        require(points.all { it.latitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude.isFinite() && it.longitude in -180.0..180.0 }) {
            "Yahoo coordinates are invalid"
        }
        require(points.map { it.id }.toSet().size == points.size) { "Yahoo coordinate identifiers must be unique" }
        require(points.map { it.latitude to it.longitude }.toSet().size == points.size) {
            "Yahoo coordinates must be unique"
        }
        val coordinates = points.joinToString("%20") { point ->
            "${point.longitude},${point.latitude}"
        }
        val url = "$BASE_URL?appid=$encodedClientId" +
            "&coordinates=$coordinates" +
            "&output=json" +
            "&interval=5" +
            "&past=0"
        require(url.toByteArray(Charsets.UTF_8).size <= MAX_YAHOO_URL_BYTES) { "Yahoo request URL exceeds documented limit" }
        return url
    }

    internal fun parseRainObservations(
        body: String,
        points: List<RainProbePoint>,
    ): List<RainObservation> {
        val root = try {
            checkJsonComplexity(body, maxDepth = 64, maxElements = 4_096)
            json.parseToJsonElement(body).jsonObject
        } catch (error: Exception) {
            throw YahooRainParseException("Yahoo rain response is not valid JSON", error)
        }
        val features = try {
            root["Feature"]?.jsonArray
        } catch (error: Exception) {
            throw YahooRainParseException("Yahoo rain response has invalid Feature data", error)
        } ?: throw YahooRainParseException("Yahoo rain response has no Feature data")

        val usedProbeIds = mutableSetOf<String>()
        val observations = features.flatMap { featureElement ->
            val feature = try {
                featureElement.jsonObject
            } catch (error: Exception) {
                throw YahooRainParseException("Yahoo rain Feature is invalid", error)
            }
            val coordinateText = try {
                feature["Geometry"]
                    ?.jsonObject
                    ?.get("Coordinates")
                    ?.jsonPrimitive
                    ?.contentOrNull
            } catch (_: Exception) {
                null
            } ?: throw YahooRainParseException("Yahoo rain Feature has no coordinates")
            val (longitude, latitude) = parseCoordinates(coordinateText)
            if (!longitude.isFinite() || longitude !in -180.0..180.0 || !latitude.isFinite() || latitude !in -90.0..90.0) {
                throw YahooRainParseException("Yahoo rain coordinates are out of range")
            }
            val probe = nearestProbe(latitude, longitude, points)
                ?: throw YahooRainParseException("Yahoo rain response does not match a requested coordinate")
            if (!usedProbeIds.add(probe.id)) {
                throw YahooRainParseException("Yahoo rain response contains duplicate coordinates")
            }
            val weather = try {
                feature["Property"]
                    ?.jsonObject
                    ?.get("WeatherList")
                    ?.jsonObject
                    ?.get("Weather")
                    ?.jsonArray
            } catch (error: Exception) {
                throw YahooRainParseException("Yahoo rain WeatherList is invalid", error)
            } ?: throw YahooRainParseException("Yahoo rain Feature has no WeatherList")

            weather.mapNotNull { weatherElement ->
                val item = try {
                    weatherElement.jsonObject
                } catch (error: Exception) {
                    throw YahooRainParseException("Yahoo rain Weather item is invalid", error)
                }
                val type = when (safeString(item["Type"])) {
                    "observation" -> RainObservationType.Observation
                    "forecast" -> RainObservationType.Forecast
                    else -> return@mapNotNull null
                }
                val date = safeString(item["Date"])
                    ?: throw YahooRainParseException("Yahoo rain Weather item has no Date")
                val rainfall = try {
                    item["Rainfall"]?.jsonPrimitive?.doubleOrNull
                } catch (_: Exception) {
                    null
                }?.takeIf { it.isFinite() && it >= 0.0 }
                    ?: throw YahooRainParseException("Yahoo rain Weather item has invalid Rainfall")
                RainObservation(
                    probeId = probe.id,
                    type = type,
                    timestampMillis = parseYahooDate(date),
                    rainfallMmPerHour = rainfall,
                )
            }
        }

        val expectedProbeIds = points.map { it.id }.toSet()
        val usableProbeIds = observations.map { it.probeId }.toSet()
        if (usableProbeIds != expectedProbeIds) {
            throw YahooRainParseException("Yahoo rain response is missing usable weather for requested coordinates")
        }
        val hasCenterObservation = observations.any {
            it.probeId == RAIN_CENTER_PROBE_ID && it.type == RainObservationType.Observation
        }
        if (!hasCenterObservation) {
            throw YahooRainParseException("Yahoo rain response has no center observation")
        }
        return observations
    }

    private fun parseCoordinates(value: String): Pair<Double, Double> {
        val parts = value.split(",")
        if (parts.size != 2) throw YahooRainParseException("Yahoo rain coordinates are invalid")
        val longitude = parts[0].trim().toDoubleOrNull()
            ?: throw YahooRainParseException("Yahoo rain longitude is invalid")
        val latitude = parts[1].trim().toDoubleOrNull()
            ?: throw YahooRainParseException("Yahoo rain latitude is invalid")
        return longitude to latitude
    }

    private fun nearestProbe(
        latitude: Double,
        longitude: Double,
        points: List<RainProbePoint>,
    ): RainProbePoint? {
        val nearest = points.minByOrNull { point ->
            val latitudeDelta = point.latitude - latitude
            val longitudeDelta = shortestLongitudeDelta(point.longitude, longitude)
            latitudeDelta * latitudeDelta + longitudeDelta * longitudeDelta
        } ?: return null
        val latitudeDelta = nearest.latitude - latitude
        val longitudeDelta = shortestLongitudeDelta(nearest.longitude, longitude)
        val distanceSquared = latitudeDelta * latitudeDelta + longitudeDelta * longitudeDelta
        return nearest.takeIf { distanceSquared <= PROBE_MATCH_TOLERANCE_DEGREES * PROBE_MATCH_TOLERANCE_DEGREES }
    }

    private fun shortestLongitudeDelta(first: Double, second: Double): Double {
        val delta = (first - second) % 360.0
        return when {
            delta > 180.0 -> delta - 360.0
            delta < -180.0 -> delta + 360.0
            else -> delta
        }
    }

    private fun safeString(value: kotlinx.serialization.json.JsonElement?): String? = try {
        value?.jsonPrimitive?.contentOrNull
    } catch (_: Exception) {
        null
    }

    private fun parseYahooDate(value: String): Long {
        if (value.length != 12 || value.any { it !in '0'..'9' }) throw YahooRainParseException("Yahoo rain Date is invalid")
        val parser = SimpleDateFormat("yyyyMMddHHmm", Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("Asia/Tokyo")
        }
        return try {
            val position = java.text.ParsePosition(0)
            val parsed = parser.parse(value, position)
            if (parsed == null || position.index != value.length || parser.format(parsed) != value) {
                throw YahooRainParseException("Yahoo rain Date is invalid")
            }
            parsed.time
        } catch (error: YahooRainParseException) {
            throw error
        } catch (error: Exception) {
            throw YahooRainParseException("Yahoo rain Date is invalid", error)
        }
    }

    companion object {
        private const val BASE_URL = "https://map.yahooapis.jp/weather/V1/place"
        private const val PROBE_MATCH_TOLERANCE_DEGREES = 0.002
        private const val MAX_YAHOO_BYTES = 1L * 1024 * 1024
        private const val MAX_YAHOO_URL_BYTES = 2048
    }
}

class YahooRainResponseTooLargeException : YahooRainParseException("Yahoo rain response exceeded its size limit")
