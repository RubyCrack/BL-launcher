package com.ruben.launcherruby.features.weather

import android.app.Application
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WeatherResponseParserTest {
    private fun parse(temperature: String): WeatherReading? = Response.Builder()
        .request(Request.Builder().url("https://example.test/weather").build())
        .protocol(Protocol.HTTP_1_1).code(200).message("OK")
        .body("""{"current_weather":{"temperature":$temperature,"weathercode":3}}""".toResponseBody())
        .build().use(WeatherResponseParser::parse)

    @Test fun absentOrInvalidConditionNeverInventsSunshine() {
        for ((field, expected) in listOf("" to -1, ",\"weathercode\":null" to -1,
            ",\"weathercode\":\"bad\"" to -1, ",\"weathercode\":3.0" to 3)) {
            val response = Response.Builder()
                .request(Request.Builder().url("https://example.test/weather").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("{\"current_weather\":{\"temperature\":20$field}}".toResponseBody()).build()
            assertEquals(field, WeatherReading(20, expected), response.use(WeatherResponseParser::parse))
        }
    }

    @Test fun rejectsOverflowNonFiniteAndUnsupportedAmbientTemperatures() {
        for (value in listOf("1e100", "-1e100", "1e309", "-1e309", "2147483648", "-2147483649", "100.01", "-100.01")) {
            val reading = parse(value)
            assertNull(value, reading)
            assertTrue(WeatherFetchResult.fromHttp(true, reading) is WeatherFetchResult.Failure)
        }
    }
    @Test fun preservesZeroNegativeRoundingAndSupportedBoundaries() {
        for ((value, expected) in listOf("0" to 0, "-3.6" to -4, "20.7" to 21, "-100" to -100, "100" to 100)) {
            assertEquals(value, WeatherReading(expected, 3), parse(value))
        }
    }
    @Test fun missingOrMalformedTemperatureRemainsAbsent() {
        for (value in listOf("null", "{}", "\"invalid\"")) assertNull(value, parse(value))
    }
}
