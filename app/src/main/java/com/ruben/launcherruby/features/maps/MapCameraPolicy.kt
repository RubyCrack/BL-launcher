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

    fun resolve(speedKmh: Float): MapCameraProfile = resolve(speedKmh, zoomOverride = null, previous = null)

    fun resolveZoom(speedKmh: Float): Float =
        withCalibration(speedKmh) { _, lower, upper, fraction -> interpolateZoom(lower, upper, fraction) }

    internal fun resolve(
        speedKmh: Float,
        zoomOverride: Float?,
        previous: MapCameraProfile?
    ): MapCameraProfile = withCalibration(speedKmh) { speed, lower, upper, fraction ->
        val zoom = zoomOverride ?: interpolateZoom(lower, upper, fraction)
        val followsDirection = speed >= MIN_LOOK_AHEAD_SPEED_KMH
        val distance = if (followsDirection) {
            lower.forwardDistanceM + (upper.forwardDistanceM - lower.forwardDistanceM) * fraction
        } else {
            0f
        }
        if (previous != null && previous.zoom == zoom && previous.forwardDistanceM == distance &&
            previous.usesDirectionalFollow == followsDirection
        ) {
            previous
        } else {
            MapCameraProfile(zoom, distance, tiltDegrees = 0f, usesDirectionalFollow = followsDirection)
        }
    }

    private inline fun <T> withCalibration(
        speedKmh: Float,
        resolve: (Float, CalibrationPoint, CalibrationPoint, Float) -> T
    ): T {
        val speed = (speedKmh.takeIf { it.isFinite() && it >= 0f } ?: 0f).coerceAtMost(MAX_SPEED_KMH)
        val lowerIndex = calibrationPoints.indexOfLast { speed >= it.speedKmh }.coerceAtLeast(0)
        val lower = calibrationPoints[lowerIndex]
        val upper = calibrationPoints.getOrElse(lowerIndex + 1) { lower }
        val fraction = if (upper.speedKmh == lower.speedKmh) 0f
            else (speed - lower.speedKmh) / (upper.speedKmh - lower.speedKmh)
        return resolve(speed, lower, upper, fraction)
    }

    private fun interpolateZoom(lower: CalibrationPoint, upper: CalibrationPoint, fraction: Float): Float =
        quantizeZoom(lower.zoom + (upper.zoom - lower.zoom) * fraction)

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
            zoom = 17f, forwardDistanceM = 35f, tiltDegrees = 0f, usesDirectionalFollow = true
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
