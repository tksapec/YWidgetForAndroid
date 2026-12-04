package com.tksapec.ywidget.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WeatherForecastClientTest {
    @Test
    fun parsesHourlyAndDailyValuesAndPreservesMissingOrOutOfRangeFields() {
        val body = """
            {
              "timezone":"Asia/Tokyo",
              "hourly":{"time":[1796342400,1796346000],"temperature_2m":[12.5,null],"weather_code":[3,61],"precipitation_probability":[40,140]},
              "daily":{"time":[1796310000],"temperature_2m_min":[5.0],"temperature_2m_max":[18.0],"weather_code":[2]}
            }
        """.trimIndent()
        val result = WeatherForecastClient().parse(body, nowMillis = 1_796_342_000_000L)
        assertEquals("Asia/Tokyo", result.timezone)
        assertEquals(2, result.hourly.size)
        assertEquals(12.5, result.hourly[0].temperatureCelsius!!, 0.0)
        assertNull(result.hourly[1].temperatureCelsius)
        assertNull(result.hourly[1].precipitationProbabilityPercent)
        assertEquals(2, result.daily.single().weatherCode)
    }

    @Test
    fun rejectsUnboundedForecastArraysAndInvalidTimeZone() {
        val tooMany = (0..24).joinToString(",") { (1_796_342_400 + it * 3_600).toString() }
        val body = """{"timezone":"UTC","hourly":{"time":[$tooMany]},"daily":{"time":[1796310000]}}"""
        assertThrows(WeatherDataException::class.java) { WeatherForecastClient().parse(body, 1_796_342_000_000L) }
        assertThrows(WeatherDataException::class.java) {
            WeatherForecastClient().parse("""{"timezone":"\u0000","hourly":{"time":[1796342400]},"daily":{"time":[1796310000]}}""", 1_796_342_000_000L)
        }
    }

    @Test
    fun rejectsPastTimesMismatchedArraysAndEmptyValuesInsteadOfFreshCaching() {
        val now = 1_796_342_000_000L
        val old = """{"timezone":"UTC","hourly":{"time":[1790000000],"temperature_2m":[10]},"daily":{"time":[1790000000],"temperature_2m_min":[1]}}"""
        val mismatched = """{"timezone":"UTC","hourly":{"time":[1796342400,1796346000],"temperature_2m":[10]},"daily":{"time":[1796310000],"weather_code":[0]}}"""
        val empty = """{"timezone":"UTC","hourly":{"time":[1796342400],"temperature_2m":[null],"weather_code":[null]},"daily":{"time":[1796310000],"weather_code":[null]}}"""
        assertThrows(WeatherDataException::class.java) { WeatherForecastClient().parse(old, now) }
        assertThrows(WeatherDataException::class.java) { WeatherForecastClient().parse(mismatched, now) }
        assertThrows(WeatherDataException::class.java) { WeatherForecastClient().parse(empty, now) }
    }
}
