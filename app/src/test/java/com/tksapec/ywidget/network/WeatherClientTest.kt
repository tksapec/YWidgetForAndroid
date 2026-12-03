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
            WeatherClient().parseCurrentWeather("""{"current":{"temperature_2m":24.5}}""")
        }.exceptionOrNull()

        assertEquals(WEATHER_CODE_ERROR_MESSAGE, error?.message)
    }

    @Test
    fun parseCurrentWeatherRequiresTemperature() {
        val error = runCatching {
            WeatherClient().parseCurrentWeather("""{"current":{"weather_code":1}}""")
        }.exceptionOrNull()

        assertEquals(WEATHER_TEMPERATURE_ERROR_MESSAGE, error?.message)
    }

    @Test
    fun parseCurrentWeatherReturnsWeather() {
        val weather = WeatherClient().parseCurrentWeather(
            """{"current":{"weather_code":2,"temperature_2m":21.5}}""",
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
                    """{"current":{"weather_code":2,"temperature_2m":$value}}""",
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
                """{"current":{"weather_code":2,"temperature_2m":$value}}""",
            )

            assertEquals(expected, weather.temperatureCelsius, 0.0)
        }
    }
}
