package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.WEATHER_CODE_ERROR_MESSAGE
import com.tksapec.ywidget.data.WEATHER_DATA_FORMAT_ERROR_MESSAGE
import com.tksapec.ywidget.data.WEATHER_TEMPERATURE_ERROR_MESSAGE
import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherClientTest {
    @Test
    fun parseCurrentWeatherRequiresCurrentObject() {
        val error = runCatching {
            WeatherClient().parseCurrentWeather("""{}""")
        }.exceptionOrNull()

        assertEquals(WEATHER_DATA_FORMAT_ERROR_MESSAGE, error?.message)
    }

    @Test
    fun parseCurrentWeatherRequiresWeatherCode() {
        val error = runCatching {
            WeatherClient().parseCurrentWeather("""{"current":{"time":1787446800,"temperature_2m":24.5}}""", 1_787_446_800_000L)
        }.exceptionOrNull()

        assertEquals(WEATHER_CODE_ERROR_MESSAGE, error?.message)
    }

    @Test
    fun parseCurrentWeatherRequiresTemperature() {
        val error = runCatching {
            WeatherClient().parseCurrentWeather("""{"current":{"time":1787446800,"weather_code":1}}""", 1_787_446_800_000L)
        }.exceptionOrNull()

        assertEquals(WEATHER_TEMPERATURE_ERROR_MESSAGE, error?.message)
    }

    @Test
    fun parseCurrentWeatherReturnsWeather() {
        val weather = WeatherClient().parseCurrentWeather(
            """{"current":{"time":1787446800,"weather_code":2,"temperature_2m":21.5}}""",
            1_787_446_800_000L,
        )

        assertEquals(2, weather.code)
        assertEquals(21.5, weather.temperatureCelsius, 0.001)
    }

    @Test
    fun parseCurrentWeatherRejectsNonFiniteAndOverflowTemperatures() {
        val invalidValues = listOf(
            "NaN",
            "Infinity",
            "-Infinity",
            "1e999",
            "\"NaN\"",
            "\"Infinity\"",
            "\"-Infinity\"",
            "\"1e999\"",
        )

        invalidValues.forEach { value ->
            val error = runCatching {
                WeatherClient().parseCurrentWeather(
                    """{"current":{"time":1787446800,"weather_code":2,"temperature_2m":$value}}""",
                1_787_446_800_000L,
                )
            }.exceptionOrNull()

            assertEquals("Failed for $value", WEATHER_TEMPERATURE_ERROR_MESSAGE, error?.message)
        }
    }

    @Test
    fun parseCurrentWeatherPreservesNegativeZeroAndStringTemperatures() {
        val inputs = listOf(
            "-8.5" to -8.5,
            "0" to 0.0,
            "18.25" to 18.25,
            "\"21.5\"" to 21.5,
        )

        inputs.forEach { (value, expected) ->
            val weather = WeatherClient().parseCurrentWeather(
                """{"current":{"time":1787446800,"weather_code":2,"temperature_2m":$value}}""",
                1_787_446_800_000L,
            )

            assertEquals(expected, weather.temperatureCelsius, 0.0)
        }
    }

    @Test fun currentWeatherRequiresRecentUnixTimestamp() {
        val now = 1_800_000_000_000L
        val body = """{"current":{"time":1799999900,"weather_code":2,"temperature_2m":12.5}}"""
        val weather = WeatherClient().parseCurrentWeather(body, now)
        assertEquals(1_799_999_900_000L, weather.validAtMillis)
        val stale = runCatching { WeatherClient().parseCurrentWeather("""{"current":{"time":1799990000,"weather_code":2,"temperature_2m":12.5}}""", now) }.exceptionOrNull()
        org.junit.Assert.assertTrue(stale is WeatherDataException)
    }

    @Test fun currentWeatherRejectsUnrepresentableDisplayTemperature() {
        val error = runCatching { WeatherClient().parseCurrentWeather("""{"current":{"time":1800000000,"weather_code":2,"temperature_2m":1e20}}""", 1_800_000_000_000L) }.exceptionOrNull()
        assertEquals(WEATHER_TEMPERATURE_ERROR_MESSAGE, error?.message)
    }

    @Test fun weatherJsonNestingIsBoundedBeforeParsing() {
        val nested = "{".repeat(17) + "0" + "}".repeat(17)
        val error = runCatching { WeatherClient().parseCurrentWeather(nested, 1_800_000_000_000L) }.exceptionOrNull()
        assertEquals(WEATHER_DATA_FORMAT_ERROR_MESSAGE, error?.message)
    }
}
