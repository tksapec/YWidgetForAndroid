package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.NewsCategory
import com.tksapec.ywidget.data.RAIN_CENTER_PROBE_ID
import com.tksapec.ywidget.data.RainProbePoint
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientTransportTest {
    @Test fun rssClientAcceptsExactDecodedLimitAndRejectsOneByteMore() {
        val inner = "<rss><channel><item><title>A</title><link>https://example.test/a</link></item>"
        val end = "</channel></rss>"
        val body = fit(inner, end, RSS_LIMIT)
        val exactConnection = MemoryConnection(URL(NewsCategory.Top.rssUrl), body)
        assertEquals(1, RssClient().fetch(NewsCategory.Top) { exactConnection }.size)
        assertTrue(exactConnection.disconnected)
        assertTrue(exactConnection.streamClosed)

        val overConnection = MemoryConnection(URL(NewsCategory.Top.rssUrl), body + byteArrayOf(' '.code.toByte()))
        assertTrue(runCatching { RssClient().fetch(NewsCategory.Top) { overConnection } }.exceptionOrNull() is RssResponseTooLargeException)
        assertTrue(overConnection.disconnected)
        assertTrue(overConnection.streamClosed)
    }

    @Test fun weatherClientBoundsExpandedGzipWithoutTrustingContentLength() {
        val prefix = """{"current":{"time":1800000000,"weather_code":1,"temperature_2m":0.0}}"""
        val body = fit(prefix.removeSuffix("}"), "}", WEATHER_LIMIT)
        val compressed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(body) } }.toByteArray()
        val exact = MemoryConnection(URL("https://api.open-meteo.com/v1/forecast"), compressed, encoding = "gzip", declaredLength = 1L)
        val weather = WeatherClient({ exact }) { 1_800_000_000_000L }.fetch(35.0, 135.0)
        assertEquals(0.0, weather.temperatureCelsius, 0.0)
        assertTrue(exact.disconnected)
        assertTrue(exact.streamClosed)

        val oversizedBody = "$prefix${" ".repeat(WEATHER_LIMIT - prefix.length)} ".toByteArray()
        val over = MemoryConnection(URL("https://api.open-meteo.com/v1/forecast"), oversizedBody, declaredLength = 0L)
        assertTrue(runCatching { WeatherClient({ over }) { 1_800_000_000_000L }.fetch(35.0, 135.0) }.exceptionOrNull() is WeatherResponseTooLargeException)
        assertTrue(over.disconnected)
        assertTrue(over.streamClosed)

        val invalidGzip = MemoryConnection(URL("https://api.open-meteo.com/v1/forecast"), byteArrayOf(1, 2, 3), encoding = "gzip")
        assertTrue(runCatching { WeatherClient({ invalidGzip }) { 1_800_000_000_000L }.fetch(35.0, 135.0) }.exceptionOrNull() is WeatherDataException)
        assertTrue(invalidGzip.disconnected)
        assertTrue(invalidGzip.streamClosed)
    }

    @Test fun yahooClientBoundsActualDecodedBodyAndDisconnects() {
        val points = listOf(
            RainProbePoint(RAIN_CENTER_PROBE_ID, 35.0, 135.0, true),
            RainProbePoint("w", 35.0, 134.97),
        )
        val json = """{"Feature":[{"Geometry":{"Coordinates":"135.000000,35.000000"},"Property":{"WeatherList":{"Weather":[{"Type":"observation","Date":"202608230900","Rainfall":0}]}}},{"Geometry":{"Coordinates":"134.970000,35.000000"},"Property":{"WeatherList":{"Weather":[{"Type":"forecast","Date":"202608230910","Rainfall":0}]}}}]}"""
        val body = fit(json.removeSuffix("}"), "}", YAHOO_LIMIT)
        val exact = MemoryConnection(URL("https://map.yahooapis.jp/weather/V1/place"), body)
        assertEquals(2, YahooRainClient("test-client") { exact }.fetch(points).size)
        assertTrue(exact.disconnected)
        assertTrue(exact.streamClosed)

        val over = MemoryConnection(URL("https://map.yahooapis.jp/weather/V1/place"), body + byteArrayOf(' '.code.toByte()))
        val error = runCatching { YahooRainClient("test-client") { over }.fetch(points) }.exceptionOrNull()
        assertTrue("actual failure: ${error?.javaClass?.name}: ${error?.message}", error is YahooRainResponseTooLargeException)
        assertTrue(over.disconnected)
        assertTrue(over.streamClosed)

        val invalidGzip = MemoryConnection(URL("https://map.yahooapis.jp/weather/V1/place"), byteArrayOf(1, 2, 3), encoding = "gzip")
        assertTrue(runCatching { YahooRainClient("test-client") { invalidGzip }.fetch(points) }.exceptionOrNull() is YahooRainParseException)
        assertTrue(invalidGzip.disconnected)
        assertTrue(invalidGzip.streamClosed)

        val truncated = MemoryConnection(
            URL("https://map.yahooapis.jp/weather/V1/place"),
            byteArrayOf(0x1f, 0x8b.toByte(), 0x08),
            encoding = "gzip",
            declaredLength = 20,
        )
        assertTrue(runCatching { YahooRainClient("test-client") { truncated }.fetch(points) }.exceptionOrNull() is YahooRainTransportException)
        assertTrue(truncated.disconnected)
    }

    @Test fun yahooInterruptedIoKeepsRetryableTypeWithoutLeakingRequestUrl() {
        val points = listOf(RainProbePoint(RAIN_CENTER_PROBE_ID, 35.0, 135.0, true))
        val failure = InterruptedIOException("https://map.yahooapis.jp/weather/V1/place?appid=private-token")
        val connection = object : HttpURLConnection(URL("https://map.yahooapis.jp/weather/V1/place")) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = 200
            override fun getInputStream(): InputStream = object : InputStream() {
                override fun read(): Int = throw failure
            }
        }

        val error = runCatching { YahooRainClient("private-token") { connection }.fetch(points) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(error !is YahooRainParseException)
        assertTrue(!error?.message.orEmpty().contains("private-token"))
        assertTrue(!error?.message.orEmpty().contains("map.yahooapis.jp"))
    }

    private class MemoryConnection(
        url: URL,
        private val body: ByteArray,
        private val encoding: String? = null,
        private val declaredLength: Long = -1L,
    ) : HttpURLConnection(url) {
        var disconnected = false
        var streamClosed = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getContentLengthLong() = declaredLength
        override fun getHeaderField(name: String): String? = if (name.equals("Content-Encoding", true)) encoding else null
        override fun getInputStream(): InputStream = object : FilterInputStream(ByteArrayInputStream(body)) {
            override fun close() { streamClosed = true; super.close() }
        }
    }

    private fun fit(prefix: String, suffix: String, size: Int): ByteArray {
        val spaces = size - prefix.toByteArray().size - suffix.toByteArray().size
        require(spaces >= 0)
        return (prefix + " ".repeat(spaces) + suffix).toByteArray()
    }

    companion object {
        private const val RSS_LIMIT = 2 * 1024 * 1024
        private const val WEATHER_LIMIT = 256 * 1024
        private const val YAHOO_LIMIT = 1024 * 1024
    }
}
