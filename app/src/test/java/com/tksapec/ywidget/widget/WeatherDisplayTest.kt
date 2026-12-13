package com.tksapec.ywidget.widget

import com.tksapec.ywidget.data.WeatherLocationMode
import com.tksapec.ywidget.data.CURRENT_LOCATION_UNAVAILABLE_MESSAGE
import com.tksapec.ywidget.data.WidgetSettings
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherDisplayTest {
    @Test
    fun disabledWeatherHasNoDisplay() {
        assertNull(weatherDisplay(WidgetSettings(), now = 10_000L))
    }

    @Test
    fun configuredButDisabledWeatherHasExplicitState() {
        val display = weatherDisplay(
            WidgetSettings(weatherLocationMode = WeatherLocationMode.Fixed),
            now = 10_000L,
        )!!
        assertEquals("天気OFF", display.text)
        assertFalse(display.isWarning)
    }

    @Test
    fun missingWeatherCacheIsNotShownAsCurrent() {
        assertEquals(
            "天気未取得",
            weatherDisplay(
                WidgetSettings(weatherEnabled = true, weatherLocationMode = WeatherLocationMode.Fixed),
                now = 10_000L,
            )?.text,
        )
    }

    @Test
    fun activeWeatherRefreshShowsUpdating() {
        val settings = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Current,
            weatherRefreshing = true,
            refreshStartedAtMillis = 1_000L,
        )

        val display = weatherDisplay(settings, now = 2_000L)!!

        assertEquals("天気更新中...", display.text)
        assertFalse(display.isWarning)
    }

    @Test
    fun firstWeatherFailureShowsErrorOnly() {
        val settings = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Current,
            lastWeatherError = "現在地を取得できませんでした",
        )

        val display = weatherDisplay(settings, now = 10_000L)!!

        assertEquals("現在地未取得", display.text)
        assertTrue(display.isWarning)
    }

    @Test
    fun currentLocationFailureIsShortenedForWidget() {
        val display = weatherDisplay(
            WidgetSettings(
                weatherEnabled = true,
                weatherLocationMode = WeatherLocationMode.Current,
                lastWeatherError = CURRENT_LOCATION_UNAVAILABLE_MESSAGE,
            ),
            now = 10_000L,
        )!!

        assertEquals("現在地未取得", display.text)
        assertTrue(display.isWarning)
    }

    @Test
    fun unknownLongWeatherFailureDoesNotFillHeader() {
        val display = weatherDisplay(
            WidgetSettings(
                weatherEnabled = true,
                weatherLocationMode = WeatherLocationMode.Current,
                lastWeatherError = "予期しない長いエラー内容のためヘッダーを占有するテキスト",
            ),
            now = 10_000L,
        )!!

        assertEquals("天気取得失敗", display.text)
        assertTrue(display.isWarning)
    }

    @Test
    fun missingLocationPermissionIsDistinctFromGenericWeatherFailure() {
        val display = weatherDisplay(
            WidgetSettings(
                weatherEnabled = true,
                weatherLocationMode = WeatherLocationMode.Current,
                lastWeatherError = "位置情報が許可されていません",
            ),
            now = 10_000L,
        )!!
        assertEquals("位置権限なし", display.text)
        assertTrue(display.isWarning)
    }

    @Test
    fun failedRefreshKeepsLastSuccessfulWeather() {
        val settings = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            locationLabel = "東京",
            weatherCode = 1,
            temperatureCelsius = 24.8,
            lastWeatherError = "天気取得失敗",
        )

        val display = weatherDisplay(settings, now = 10_000L)!!

        assertEquals("東京 ⛅ 24℃ / 更新失敗", display.text)
        assertTrue(display.isWarning)
    }

    @Test
    fun activeRefreshKeepsLastSuccessfulWeather() {
        val settings = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            locationLabel = "東京",
            weatherCode = 1,
            temperatureCelsius = 24.8,
            weatherUpdatedAtMillis = 1_000L,
            weatherRefreshing = true,
            refreshStartedAtMillis = 1_000L,
        )

        val display = weatherDisplay(settings, now = 2_000L)!!

        assertEquals("東京 ⛅ 24℃", display.text)
        assertFalse(display.isWarning)
        assertFalse(display.text.contains("更新中"))
    }

    @Test
    fun completedRefreshFlagDoesNotOverrideWeatherData() {
        val settings = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            locationLabel = "東京",
            weatherCode = 0,
            temperatureCelsius = 25.2,
            weatherUpdatedAtMillis = 1_000L,
            weatherRefreshing = true,
            refreshStartedAtMillis = 1_000L,
            lastRefreshFinishedAtMillis = 2_000L,
            lastRefreshResult = com.tksapec.ywidget.data.RefreshResult.Success,
        )

        assertEquals("東京 ☀ 25℃", weatherDisplay(settings, now = 3_000L)?.text)
    }

    @Test
    fun successfulWeatherUsesNormalDisplay() {
        val settings = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            locationLabel = "東京",
            weatherCode = 0,
            temperatureCelsius = 25.2,
            weatherUpdatedAtMillis = 1_000L,
        )

        val display = weatherDisplay(settings, now = 10_000L)!!

        assertEquals("東京 ☀ 25℃", display.text)
        assertFalse(display.isWarning)
    }

    @Test
    fun economyModeUsesTheEffectiveRefreshIntervalForWeatherStaleness() {
        val updatedAtMillis = 1_000L
        val economySettings = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            updateIntervalMinutes = 30L,
            economyModeEnabled = true,
            locationLabel = "東京",
            weatherCode = 0,
            temperatureCelsius = 25.0,
            weatherUpdatedAtMillis = updatedAtMillis,
        )

        val beforeEffectiveInterval = weatherDisplay(
            economySettings,
            now = updatedAtMillis + 60L * 60_000L - 1L,
        )!!
        assertEquals("東京 ☀ 25℃", beforeEffectiveInterval.text)
        assertFalse(beforeEffectiveInterval.isWarning)

        val atEffectiveInterval = weatherDisplay(
            economySettings,
            now = updatedAtMillis + 60L * 60_000L,
        )!!
        assertEquals("東京 ☀ 25℃ / 古い", atEffectiveInterval.text)
        assertTrue(atEffectiveInterval.isWarning)

        val standardMode = weatherDisplay(
            economySettings.copy(economyModeEnabled = false),
            now = updatedAtMillis + 30L * 60_000L,
        )!!
        assertEquals("東京 ☀ 25℃ / 古い", standardMode.text)
        assertTrue(standardMode.isWarning)
    }

    @Test
    fun glanceSettingsFlowEmitsLatestDataAndReappliesLocationPermissionRedaction() = runBlocking {
        var hasPermission = true
        val first = WidgetSettings(
            weatherEnabled = true,
            weatherLocationMode = WeatherLocationMode.Current,
            locationLabel = "東京",
            weatherCode = 0,
            temperatureCelsius = 25.0,
            rainAlertLevel = com.tksapec.ywidget.data.RainAlertLevel.Raining,
            rainAlertMinutesUntilRain = 10,
            rainAlertRainAtMillis = 20_000L,
            rainAlertRainfallMmPerHour = 8.0,
            rainAlertUpdatedAtMillis = 1_000L,
        )
        val latest = first.copy(
            locationLabel = "大阪",
            weatherCode = 3,
            temperatureCelsius = 21.0,
            weatherUpdatedAtMillis = 2_000L,
            weatherRefreshing = false,
            refreshStartedAtMillis = 0L,
        )

        val source = flow {
            emit(first)
            emit(latest)
            hasPermission = false
            emit(latest.copy(locationLabel = "札幌"))
        }
        val collected = glanceSettingsFlow(source) { hasPermission }.toList()
        assertEquals(3, collected.size)
        assertEquals("大阪", collected[1].locationLabel)
        assertEquals(21.0, collected[1].temperatureCelsius!!, 0.0)
        val redacted = collected.last()
        assertNull(redacted.locationLabel)
        assertNull(redacted.weatherCode)
        assertNull(redacted.temperatureCelsius)
        assertEquals(0L, redacted.weatherUpdatedAtMillis)
        assertEquals("位置情報が許可されていません", redacted.lastWeatherError)
        assertEquals(com.tksapec.ywidget.data.RainAlertLevel.None, redacted.rainAlertLevel)
        assertNull(redacted.rainAlertMinutesUntilRain)
        assertNull(redacted.rainAlertRainAtMillis)
        assertNull(redacted.rainAlertRainfallMmPerHour)
        assertEquals(0L, redacted.rainAlertUpdatedAtMillis)
    }
}
