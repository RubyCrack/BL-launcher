package com.ruben.launcherruby.features.maps

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class GeoCoordinate(
    val latitude: Double,
    val longitude: Double
)

data class MapCameraProfile(
    val zoom: Float,
    val forwardDistanceM: Float,
    val tiltDegrees: Float,
    val usesDirectionalFollow: Boolean
)

class MapCameraPolicy {

    fun fixedProfile(): MapCameraProfile = FIXED_PROFILE

    fun resolve(speedKmh: Float): MapCameraProfile {
        val resolvedSpeedKmh = speedKmh.takeIf { it.isFinite() && it >= 0f } ?: 0f
        val speed = resolvedSpeedKmh.coerceAtMost(MAX_SPEED_KMH)
        val lowerPointIndex = calibrationPoints.indexOfLast { speed >= it.speedKmh }
            .coerceAtLeast(0)
        val lower = calibrationPoints[lowerPointIndex]
        val upper = calibrationPoints.getOrElse(lowerPointIndex + 1) { lower }
        val interpolation = if (upper.speedKmh == lower.speedKmh) {
            0f
        } else {
            (speed - lower.speedKmh) / (upper.speedKmh - lower.speedKmh)
        }
        val usesDirectionalFollow = speed >= MIN_LOOK_AHEAD_SPEED_KMH

        return MapCameraProfile(
            zoom = quantizeZoom(lower.zoom + (upper.zoom - lower.zoom) * interpolation),
            forwardDistanceM = if (usesDirectionalFollow) {
                lower.forwardDistanceM + (upper.forwardDistanceM - lower.forwardDistanceM) * interpolation
            } else {
                0f
            },
            tiltDegrees = 0f,
            usesDirectionalFollow = usesDirectionalFollow
        )
    }

    fun project(
        position: GeoCoordinate,
        bearingDegrees: Float,
        distanceM: Float
    ): GeoCoordinate {
        if (!bearingDegrees.isFinite() || !distanceM.isFinite() || distanceM <= 0f) {
            return position
        }

        val angularDistance = distanceM / EARTH_RADIUS_M
        val bearingRadians = Math.toRadians(bearingDegrees.toDouble())
        val latitudeRadians = Math.toRadians(position.latitude)
        val longitudeRadians = Math.toRadians(position.longitude)
        val destinationLatitude = kotlin.math.asin(
            (sin(latitudeRadians) * cos(angularDistance) +
                cos(latitudeRadians) * sin(angularDistance) * cos(bearingRadians)).coerceIn(-1.0, 1.0)
        )
        val destinationLongitude = longitudeRadians + atan2(
            sin(bearingRadians) * sin(angularDistance) * cos(latitudeRadians),
            cos(angularDistance) - sin(latitudeRadians) * sin(destinationLatitude)
        )

        return GeoCoordinate(
            latitude = Math.toDegrees(destinationLatitude),
            longitude = wrapLongitude(Math.toDegrees(destinationLongitude))
        )
    }

    private fun quantizeZoom(zoom: Float): Float =
        (zoom * 10f).roundToInt() / 10f

    private fun wrapLongitude(longitude: Double): Double =
        ((longitude + 540.0) % 360.0) - 180.0

    private data class CalibrationPoint(
        val speedKmh: Float,
        val zoom: Float,
        val forwardDistanceM: Float
    )

    private companion object {
        private val FIXED_PROFILE = MapCameraProfile(
            zoom = 17f, forwardDistanceM = 35f, tiltDegrees = 20f, usesDirectionalFollow = true
        )
        private const val EARTH_RADIUS_M = 6_371_000.0
        private const val MIN_LOOK_AHEAD_SPEED_KMH = 5f
        private const val MAX_SPEED_KMH = 120f

        private val calibrationPoints = listOf(
            CalibrationPoint(speedKmh = 0f, zoom = 17.4f, forwardDistanceM = 0f),
            CalibrationPoint(speedKmh = 20f, zoom = 17.2f, forwardDistanceM = 15f),
            CalibrationPoint(speedKmh = 50f, zoom = 16.7f, forwardDistanceM = 35f),
            CalibrationPoint(speedKmh = 90f, zoom = 16.1f, forwardDistanceM = 60f),
            CalibrationPoint(speedKmh = 120f, zoom = 15.7f, forwardDistanceM = 80f)
        )
    }
}
