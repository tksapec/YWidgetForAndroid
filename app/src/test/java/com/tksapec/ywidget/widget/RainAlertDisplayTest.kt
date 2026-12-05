package com.tksapec.ywidget.widget

import com.tksapec.ywidget.data.RAINING_ALERT_MAX_AGE_MILLIS
import com.tksapec.ywidget.data.RainAlertLevel
import com.tksapec.ywidget.data.WidgetSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RainAlertDisplayTest {
    @Test
    fun rainBannerForegroundMeetsContrastForWarningColors() {
        assertTrue(rainAlertUsesDarkForeground(RainAlertLevel.Soon, isHeavy = false))
        assertTrue(rainAlertUsesDarkForeground(RainAlertLevel.Watch, isHeavy = false))
        assertFalse(rainAlertUsesDarkForeground(RainAlertLevel.Imminent, isHeavy = false))
        assertFalse(rainAlertUsesDarkForeground(RainAlertLevel.Raining, isHeavy = true))
        assertTrue(contrastRatio(0xFFEF6C00.toInt(), 0xFF151515.toInt()) >= 4.5)
        assertTrue(contrastRatio(0xFFF9A825.toInt(), 0xFF151515.toInt()) >= 4.5)
        assertTrue(contrastRatio(0xFFBF360C.toInt(), 0xFFFFFFFF.toInt()) >= 4.5)
        assertTrue(contrastRatio(0xFFC62828.toInt(), 0xFFFFFFFF.toInt()) >= 4.5)
    }

    @Test
    fun noAlertProducesNoBanner() {
        assertNull(rainAlertDisplay(WidgetSettings(), now = 10_000L))
    }

    @Test
    fun disabledRainAlertNeverShowsStoredBanner() {
        val stored = settings(
            level = RainAlertLevel.Raining,
            minutes = 0,
            rainfall = 3.0,
            updatedAt = 10_000L,
            rainAt = 10_000L,
        ).copy(rainAlertEnabled = false)

        assertNull(rainAlertDisplay(stored, now = 10_000L))
    }

    @Test
    fun staleRainingAlertProducesNoBannerAfterFifteenMinutes() {
        val settings = settings(
            level = RainAlertLevel.Raining,
            minutes = 0,
            rainfall = 2.0,
            updatedAt = 1_000L,
            rainAt = 1_000L,
        )

        assertNull(rainAlertDisplay(settings, now = 1_001L + RAINING_ALERT_MAX_AGE_MILLIS))
    }

    @Test
    fun currentRainIsClearlyLabeled() {
        val display = rainAlertDisplay(
            settings(
                level = RainAlertLevel.Raining,
                minutes = 0,
                rainfall = 3.25,
                updatedAt = 10_000L,
                rainAt = 10_000L,
            ),
            now = 10_000L,
        )!!

        assertEquals(RainAlertLevel.Raining, display.level)
        assertEquals("☔ 現在やや強い雨が降っています 3.3 mm/h", display.text)
        assertFalse(display.isHeavy)
    }

    @Test
    fun countdownUsesAbsoluteRainTimeInsteadOfStoredMinutes() {
        val rainAt = 20 * 60_000L
        val display = rainAlertDisplay(
            settings(
                level = RainAlertLevel.Imminent,
                minutes = 15,
                rainfall = 1.2,
                updatedAt = 10 * 60_000L,
                rainAt = rainAt,
            ),
            now = 15 * 60_000L,
        )!!

        assertEquals("☔ 5分以内に雨 1.2 mm/h", display.text)
    }

    @Test
    fun storedWatchEscalatesToImminentWhileItsEffectiveFreshnessIsStillValid() {
        val updatedAt = 10_000L
        val rainAt = updatedAt + 35 * 60_000L
        val display = rainAlertDisplay(
            settings(
                level = RainAlertLevel.Watch,
                minutes = 35,
                rainfall = 1.2,
                updatedAt = updatedAt,
                rainAt = rainAt,
            ),
            now = updatedAt + 20 * 60_000L,
        )!!

        assertEquals(RainAlertLevel.Imminent, display.level)
        assertEquals("☔ 15分以内に雨 1.2 mm/h", display.text)
    }

    @Test
    fun oldWatchForecastIsHiddenAfterItEscalatesToImminent() {
        val updatedAt = 10_000L
        val rainAt = updatedAt + 50 * 60_000L

        assertNull(
            rainAlertDisplay(
                settings(
                    level = RainAlertLevel.Watch,
                    minutes = 50,
                    rainfall = 1.2,
                    updatedAt = updatedAt,
                    rainAt = rainAt,
                ),
                now = updatedAt + 40 * 60_000L,
            ),
        )
    }

    @Test
    fun nearbyForecastAtItsPredictedTimeSaysSoonRatherThanCurrentRain() {
        val now = 10_000L
        val display = rainAlertDisplay(
            settings(
                level = RainAlertLevel.Imminent,
                minutes = 0,
                rainfall = 1.5,
                nearbyOnly = true,
                updatedAt = now,
                rainAt = now,
            ),
            now = now,
        )!!

        assertEquals("☔ 周辺でまもなく雨 1.5 mm/h", display.text)
    }

    @Test
    fun centerForecastAtItsPredictedTimeUsesNaturalSoonWording() {
        val now = 10_000L
        val display = rainAlertDisplay(
            settings(
                level = RainAlertLevel.Imminent,
                minutes = 0,
                rainfall = 1.0,
                updatedAt = now,
                rainAt = now,
            ),
            now = now,
        )!!

        assertEquals("☔ まもなく雨 1.0 mm/h", display.text)
    }

    @Test
    fun sixtyMinuteCenterWatchUsesPossibilityWording() {
        val now = 10_000L
        val display = rainAlertDisplay(
            settings(
                level = RainAlertLevel.Watch,
                minutes = 60,
                rainfall = 0.8,
                updatedAt = now,
                rainAt = now + 60 * 60_000L,
            ),
            now = now,
        )!!

        assertEquals(RainAlertLevel.Watch, display.level)
        assertTrue(display.text.contains("60分以内に雨の可能性"))
        assertFalse(display.isHeavy)
    }

    @Test
    fun heavyRainIsMarkedForStrongBannerEvenWhenForecastIsLater() {
        val now = 10_000L
        val display = rainAlertDisplay(
            settings(
                level = RainAlertLevel.Watch,
                minutes = 50,
                rainfall = 12.0,
                updatedAt = now,
                rainAt = now + 50 * 60_000L,
            ),
            now = now,
        )!!

        assertTrue(display.isHeavy)
        assertTrue(display.text.contains("強い雨"))
    }

    private fun settings(
        level: RainAlertLevel,
        minutes: Int?,
        rainfall: Double?,
        nearbyOnly: Boolean = false,
        updatedAt: Long,
        rainAt: Long? = null,
    ) = WidgetSettings(
        rainAlertEnabled = true,
        rainAlertLevel = level,
        rainAlertMinutesUntilRain = minutes,
        rainAlertRainAtMillis = rainAt,
        rainAlertRainfallMmPerHour = rainfall,
        rainAlertNearbyOnly = nearbyOnly,
        rainAlertUpdatedAtMillis = updatedAt,
    )

    private fun contrastRatio(background: Int, foreground: Int): Double {
        val first = luminance(background)
        val second = luminance(foreground)
        val lighter = maxOf(first, second)
        val darker = minOf(first, second)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val value = ((color ushr shift) and 0xFF) / 255.0
            return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
