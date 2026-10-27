package com.ruben.launcherruby.features.weather

import java.io.IOException

/** Supported ambient-weather range, shared by HTTP and persisted readings. */
internal fun isSupportedWeatherCelsius(value: Double): Boolean = value.isFinite() && value in -100.0..100.0

internal data class WeatherReading(
    val tempCelsius: Int,
    val weatherCode: Int
)

internal enum class WeatherFetchFailure {
    HTTP_ERROR,
    INVALID_PAYLOAD
}

internal class WeatherFetchException(
    val failure: WeatherFetchFailure
) : IOException("Weather fetch failed: $failure")

internal sealed interface WeatherFetchResult {
    data class Success(val reading: WeatherReading) : WeatherFetchResult
    data class Failure(val reason: WeatherFetchFailure) : WeatherFetchResult

    fun getOrThrow(): WeatherReading = when (this) {
        is Success -> reading
        is Failure -> throw WeatherFetchException(reason)
    }

    companion object {
        fun fromHttp(successful: Boolean, reading: WeatherReading?): WeatherFetchResult = when {
            !successful -> Failure(WeatherFetchFailure.HTTP_ERROR)
            reading == null -> Failure(WeatherFetchFailure.INVALID_PAYLOAD)
            else -> Success(reading)
        }
    }
}
