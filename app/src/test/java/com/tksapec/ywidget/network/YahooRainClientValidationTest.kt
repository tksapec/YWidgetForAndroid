package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.RAIN_CENTER_PROBE_ID
import com.tksapec.ywidget.data.RainProbePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YahooRainClientValidationTest {
    private val points = listOf(
        RainProbePoint(RAIN_CENTER_PROBE_ID, latitude = 35.0, longitude = 135.0, isCenter = true),
        RainProbePoint("w", latitude = 35.0, longitude = 134.97),
    )

    @Test(expected = YahooRainParseException::class)
    fun rejectsFeatureFarFromEveryRequestedProbe() {
        YahooRainClient("client-id").parseRainObservations(
            response(
                feature("130.000000,30.000000", type = "observation"),
                feature("134.970000,35.000000", type = "forecast"),
            ),
            points,
        )
    }

    @Test(expected = YahooRainParseException::class)
    fun rejectsResponseWithoutCenterObservation() {
        YahooRainClient("client-id").parseRainObservations(
            response(
                feature("135.000000,35.000000", type = "forecast"),
                feature("134.970000,35.000000", type = "observation"),
            ),
            points,
        )
    }

    @Test(expected = YahooRainParseException::class)
    fun rejectsResponseMissingAnyRequestedProbe() {
        YahooRainClient("client-id").parseRainObservations(
            response(feature("135.000000,35.000000", type = "observation")),
            points,
        )
    }

    @Test(expected = YahooRainParseException::class)
    fun rejectsRequestedProbeWithoutRecognizedWeather() {
        YahooRainClient("client-id").parseRainObservations(
            response(
                feature("135.000000,35.000000", type = "observation"),
                feature("134.970000,35.000000", type = "unknown"),
            ),
            points,
        )
    }

    @Test(expected = YahooRainParseException::class)
    fun rejectsDuplicateFeaturesForSameProbe() {
        YahooRainClient("client-id").parseRainObservations(
            response(
                feature("135.000000,35.000000", type = "observation"),
                feature("135.000001,35.000001", type = "forecast"),
            ),
            points,
        )
    }

    @Test
    fun rejectsNonFiniteOverflowNegativeAndInvalidRainfallValues() {
        val invalidValues = listOf(
            "NaN", "Infinity", "-Infinity", "1e999", "-0.1",
            "\"NaN\"", "\"Infinity\"", "\"-Infinity\"", "\"1e999\"", "\"-0.1\"",
            "true", "null", "{}", "[]",
        )

        invalidValues.forEach { value ->
            val error = runCatching {
                YahooRainClient("client-id").parseRainObservations(
                    response(
                        feature("135.000000,35.000000", type = "observation", rainfall = value),
                        feature("134.970000,35.000000", type = "forecast"),
                    ),
                    points,
                )
            }.exceptionOrNull()

            assertTrue("Expected parse failure for $value", error is YahooRainParseException)
            assertEquals("Yahoo rain Weather item has invalid Rainfall", error?.message)
            assertTrue("Response value leaked for $value", !error?.message.orEmpty().contains(value))
        }
    }

    @Test
    fun rejectsInvalidRainfallInForecastItems() {
        val error = runCatching {
            YahooRainClient("client-id").parseRainObservations(
                response(
                    feature("135.000000,35.000000", type = "observation"),
                    feature("134.970000,35.000000", type = "forecast", rainfall = "\"-Infinity\""),
                ),
                points,
            )
        }.exceptionOrNull()

        assertTrue(error is YahooRainParseException)
    }

    @Test
    fun rejectsMissingRainfall() {
        val error = runCatching {
            YahooRainClient("client-id").parseRainObservations(
                response(
                    feature("135.000000,35.000000", type = "observation", includeRainfall = false),
                    feature("134.970000,35.000000", type = "forecast"),
                ),
                points,
            )
        }.exceptionOrNull()

        assertTrue(error is YahooRainParseException)
        assertEquals("Yahoo rain Weather item has invalid Rainfall", error?.message)
    }

    @Test fun yahooJsonNestingIsBoundedBeforeParsing() {
        val nested = "{".repeat(65) + "0" + "}".repeat(65)
        val error = runCatching { YahooRainClient("client-id").parseRainObservations(nested, points) }.exceptionOrNull()
        assertTrue(error is YahooRainParseException)
        assertEquals(null, error?.cause)
    }

    private fun response(vararg features: String): String =
        "{\"Feature\":[${features.joinToString(",")}] }"

    private fun feature(
        coordinates: String,
        type: String,
        rainfall: String = "0.5",
        includeRainfall: Boolean = true,
    ): String {
        val rainfallProperty = if (includeRainfall) ",\"Rainfall\":$rainfall" else ""
        return """
        {
          "Geometry":{"Coordinates":"$coordinates"},
          "Property":{"WeatherList":{"Weather":[
            {"Type":"$type","Date":"202608230900"$rainfallProperty}
          ]}}
        }
    """.trimIndent()
    }
}
