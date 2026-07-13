package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WeatherFetchResultTest {
    @Test
    fun successfulHttpResponseWithPayloadReturnsReading() {
        val result = WeatherFetchResult.fromHttp(
            successful = true,
            reading = WeatherReading(tempCelsius = 21, weatherCode = 3)
        )

        assertEquals(WeatherReading(21, 3), result.getOrThrow())
    }

    @Test
    fun unsuccessfulHttpResponseIsAnExplicitFailure() {
        val result = WeatherFetchResult.fromHttp(successful = false, reading = null)

        val error = assertThrows(WeatherFetchException::class.java) {
            result.getOrThrow()
        }
        assertEquals(WeatherFetchFailure.HTTP_ERROR, error.failure)
    }

    @Test
    fun invalidPayloadIsAnExplicitFailure() {
        val result = WeatherFetchResult.fromHttp(successful = true, reading = null)

        val error = assertThrows(WeatherFetchException::class.java) {
            result.getOrThrow()
        }
        assertEquals(WeatherFetchFailure.INVALID_PAYLOAD, error.failure)
    }
}
