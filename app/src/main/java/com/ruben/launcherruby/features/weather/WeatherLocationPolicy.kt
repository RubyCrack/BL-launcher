package com.ruben.launcherruby.features.weather

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** Coordenadas inmutables y cálculo de distancia independiente de Location mutable. */
internal object WeatherLocationPolicy {
    fun roundToCell(value: Double): Double {
        val rounded = (value * 100.0).roundToLong() / 100.0
        return if (rounded == 0.0) 0.0 else rounded
    }

    data class Coordinates(val latitude: Double, val longitude: Double) {
        fun isValid(): Boolean = latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0
    }

    data class GpsFix(val coordinates: Coordinates, val sampledAtElapsedMs: Long) {
        fun recentCoordinates(nowElapsedMs: Long): Coordinates? = coordinates.takeIf {
            it.isValid() && sampledAtElapsedMs in 1..nowElapsedMs && nowElapsedMs - sampledAtElapsedMs <= 60_000L
        }
    }

    fun hasMovedBeyond(
        current: Coordinates,
        previous: Coordinates,
        thresholdMeters: Float
    ): Boolean = distanceMeters(current, previous) > thresholdMeters

    private fun distanceMeters(first: Coordinates, second: Coordinates): Float {
        val latitudeDelta = Math.toRadians(second.latitude - first.latitude)
        val longitudeDelta = Math.toRadians(second.longitude - first.longitude)
        val latitudeFirst = Math.toRadians(first.latitude)
        val latitudeSecond = Math.toRadians(second.latitude)
        val haversine = (sin(latitudeDelta / 2) * sin(latitudeDelta / 2) +
            cos(latitudeFirst) * cos(latitudeSecond) * sin(longitudeDelta / 2) * sin(longitudeDelta / 2))
            .coerceIn(0.0, 1.0)
        return (EARTH_RADIUS_METERS * 2 * atan2(sqrt(haversine), sqrt(1.0 - haversine))).toFloat()
    }

    private const val EARTH_RADIUS_METERS = 6_371_000.0
}
