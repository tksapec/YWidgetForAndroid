package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertTrue(MAX_PERSISTED_NEWS_JSON_CHARS > MAX_PERSISTED_NEWS_ITEMS * 20_000)
    }
}
