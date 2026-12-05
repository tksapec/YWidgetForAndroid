package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.Json
import org.junit.Test

class PersistedSettingsSafetyTest {
    @Test fun invalidPersistedNumbersAndLinksAreSafelyOmitted() {
        val safe = WidgetSettings(
            news = listOf(
                NewsItem("valid", "https://example.test/news"),
                NewsItem("invalid", "http://example.test/news"),
                NewsItem(" ", "https://example.test/blank"),
            ),
            fixedLatitude = Double.NaN,
            fixedLongitude = 135.0,
            lastCurrentLatitude = 35.0,
            lastCurrentLongitude = 181.0,
            temperatureCelsius = Double.POSITIVE_INFINITY,
            rainAlertRainfallMmPerHour = -1.0,
        ).sanitizePersistedValues()

        assertEquals(listOf(NewsItem("valid", "https://example.test/news")), safe.news)
        assertNull(safe.fixedLatitude)
        assertNull(safe.fixedLongitude)
        assertNull(safe.lastCurrentLatitude)
        assertNull(safe.lastCurrentLongitude)
        assertNull(safe.temperatureCelsius)
        assertNull(safe.rainAlertRainfallMmPerHour)
    }

    @Test fun newsCacheSizeMatchesCurrentParserBound() {
        val items = (0..MAX_PERSISTED_NEWS_ITEMS).map {
            NewsItem("item $it", "https://example.test/$it")
        }
        assertEquals(MAX_PERSISTED_NEWS_ITEMS, WidgetSettings(news = items).sanitizePersistedValues().news.size)
        assertTrue(MAX_PERSISTED_NEWS_JSON_BYTES > MAX_PERSISTED_NEWS_ITEMS * 20_000)
    }

    @Test fun allInvalidNewsCacheCannotKeepItsFreshTimestamp() {
        val safe = WidgetSettings(
            news = listOf(NewsItem("unsafe", "file:///tmp/article")),
            newsUpdatedAtMillis = 20_000L,
        ).sanitizePersistedValues()

        assertTrue(safe.news.isEmpty())
        assertEquals(0L, safe.newsUpdatedAtMillis)
    }

    @Test fun invalidTemperatureCannotKeepItsFreshWeatherTimestamp() {
        val safe = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            temperatureCelsius = Double.NaN,
            weatherUpdatedAtMillis = 20_000L,
        ).sanitizePersistedValues()

        assertNull(safe.temperatureCelsius)
        assertEquals(0L, safe.weatherUpdatedAtMillis)
    }

    @Test fun activeRainAlertWithMissingRainfallIsDiscardedAsOneInconsistentValue() {
        val safe = WidgetSettings(
            rainAlertLevel = RainAlertLevel.Raining,
            rainAlertRainAtMillis = 10_000L,
            rainAlertUpdatedAtMillis = 9_000L,
        ).sanitizePersistedValues()

        assertEquals(RainAlertLevel.None, safe.rainAlertLevel)
        assertNull(safe.rainAlertRainAtMillis)
        assertEquals(0L, safe.rainAlertUpdatedAtMillis)
    }

    @Test fun encodedNewsCacheIsBoundedByEscapedUtf8BytesAndKeepsOrder() {
        val news = (0 until MAX_PERSISTED_NEWS_ITEMS).map { index ->
            NewsItem("\"".repeat(16_000), "https://example.test/$index")
        }

        val cache = preparePersistedNewsCache(news, Json { encodeDefaults = true })!!

        assertTrue(cache.encodedJson.toByteArray(Charsets.UTF_8).size <= MAX_PERSISTED_NEWS_JSON_BYTES)
        assertTrue(cache.items.size < MAX_PERSISTED_NEWS_ITEMS)
        assertEquals("https://example.test/0", cache.items.first().url)
        assertEquals("https://example.test/${cache.items.lastIndex}", cache.items.last().url)
    }

    @Test fun oversizedAndMalformedPersistedNewsJsonAreRejectedBeforeDecode() {
        val oversized = " ".repeat(MAX_PERSISTED_NEWS_JSON_BYTES + 1)

        assertNull(decodePersistedNewsCache(oversized, Json))
        assertNull(decodePersistedNewsCache("{invalid", Json))
    }

    @Test fun persistedProviderErrorTextIsReplacedWithFixedDiagnosticCategories() {
        assertEquals("雨予報取得失敗", safeStoredRainAlertError("request URL included private coordinates"))
        assertEquals("雨予報HTTP 429", safeStoredRainAlertError("雨予報HTTP 429"))

        val summary = WidgetSettings(
            lastNewsError = "provider response included private text",
            lastWeatherError = "request URL included coordinates",
        ).refreshDiagnosticSummary()
        assertFalse(summary.contains("private text"))
        assertFalse(summary.contains("coordinates"))
        assertTrue(summary.contains("lastNewsError=present"))
    }
}
