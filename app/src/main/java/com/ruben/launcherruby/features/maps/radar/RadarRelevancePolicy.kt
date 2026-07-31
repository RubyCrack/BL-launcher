package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.features.maps.GeoCoordinate
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal data class RadarSelection(
    val record: RadarRecord,
    val distanceMeters: Float,
    val ahead: Boolean
)

internal class RadarRelevancePolicy {

    fun select(
        origin: GeoCoordinate,
        bearingDegrees: Float?,
        speedKmh: Float,
        records: Iterable<RadarRecord>
    ): RadarSelection? {
        if (!origin.hasValidCoordinates()) return null

        val headingReliable = bearingDegrees?.isFinite() == true &&
            speedKmh.isFinite() &&
            speedKmh >= MIN_DIRECTIONAL_SPEED_KMH
        val normalizedBearing = if (headingReliable) normalizeDegrees(requireNotNull(bearingDegrees)) else 0.0
        val coneDegrees = if (speedKmh <= URBAN_SPEED_LIMIT_KMH) {
            URBAN_FORWARD_CONE_DEGREES
        } else {
            HIGHWAY_FORWARD_CONE_DEGREES
        }
        val originLatitudeRadians = Math.toRadians(origin.latitude)
        val originLatitudeSin = sin(originLatitudeRadians)
        val originLatitudeCos = cos(originLatitudeRadians)

        var nearestRecord: RadarRecord? = null
        var nearestDistanceM = Double.POSITIVE_INFINITY
        var fallbackRecord: RadarRecord? = null
        var fallbackDistanceM = Double.POSITIVE_INFINITY
        var forwardRecord: RadarRecord? = null
        var forwardDistanceM = Double.POSITIVE_INFINITY
        var forwardScore = Double.POSITIVE_INFINITY

        for (record in records) {
            if (!record.hasValidCoordinates()) continue
            val targetLatitudeRadians = Math.toRadians(record.latitude)
            val longitudeDeltaRadians = Math.toRadians(record.longitude - origin.longitude)
            val latitudeDeltaRadians = targetLatitudeRadians - originLatitudeRadians
            val halfLatitudeSin = sin(latitudeDeltaRadians / 2.0)
            val halfLongitudeSin = sin(longitudeDeltaRadians / 2.0)
            val targetLatitudeCos = cos(targetLatitudeRadians)
            val haversine = halfLatitudeSin * halfLatitudeSin +
                originLatitudeCos * targetLatitudeCos *
                halfLongitudeSin * halfLongitudeSin
            val angularDistance = 2.0 * atan2(
                sqrt(haversine),
                sqrt((1.0 - haversine).coerceAtLeast(0.0))
            )
            val distanceM = EARTH_RADIUS_M * angularDistance
            if (!isWithinDistanceLimit(distanceM, MAX_CANDIDATE_DISTANCE_M)) continue

            if (!headingReliable) {
                if (
                    distanceM < nearestDistanceM ||
                    (distanceM == nearestDistanceM && record.id < requireNotNull(nearestRecord).id)
                ) {
                    nearestRecord = record
                    nearestDistanceM = distanceM
                }
                continue
            }

            val targetLatitudeSin = sin(targetLatitudeRadians)
            val y = sin(longitudeDeltaRadians) * targetLatitudeCos
            val x = originLatitudeCos * targetLatitudeSin -
                originLatitudeSin * targetLatitudeCos * cos(longitudeDeltaRadians)
            val initialBearingDegrees = normalizeDegrees(Math.toDegrees(atan2(y, x)))
            val angularDelta = angularDistanceDegrees(initialBearingDegrees, normalizedBearing)
            if (angularDelta <= coneDegrees) {
                val angularPenalty = angularDelta / coneDegrees * MAX_ANGULAR_PENALTY_M
                val score = distanceM + angularPenalty
                if (
                    score < forwardScore ||
                    (score == forwardScore && distanceM < forwardDistanceM) ||
                    (score == forwardScore && distanceM == forwardDistanceM &&
                        record.id < requireNotNull(forwardRecord).id)
                ) {
                    forwardRecord = record
                    forwardDistanceM = distanceM
                    forwardScore = score
                }
            } else if (
                isWithinDistanceLimit(distanceM, FALLBACK_DISTANCE_M) &&
                (distanceM < fallbackDistanceM ||
                    (distanceM == fallbackDistanceM && record.id < requireNotNull(fallbackRecord).id))
            ) {
                fallbackRecord = record
                fallbackDistanceM = distanceM
            }
        }

        val ahead = headingReliable && forwardRecord != null
        val selectedRecord = (
            if (ahead) forwardRecord else if (headingReliable) fallbackRecord else nearestRecord
        ) ?: return null
        val selectedDistanceM = if (ahead) {
            forwardDistanceM
        } else if (headingReliable) {
            fallbackDistanceM
        } else {
            nearestDistanceM
        }
        return RadarSelection(
            record = selectedRecord,
            distanceMeters = selectedDistanceM.toFloat(),
            ahead = ahead
        )
    }

    private fun angularDistanceDegrees(first: Double, second: Double): Double {
        val difference = kotlin.math.abs(normalizeDegrees(first) - normalizeDegrees(second))
        return difference.coerceAtMost(FULL_CIRCLE_DEGREES - difference)
    }

    private fun normalizeDegrees(value: Float): Double = normalizeDegrees(value.toDouble())

    private fun normalizeDegrees(value: Double): Double =
        ((value % FULL_CIRCLE_DEGREES) + FULL_CIRCLE_DEGREES) % FULL_CIRCLE_DEGREES

    private fun isWithinDistanceLimit(distanceMeters: Double, limitMeters: Double): Boolean =
        distanceMeters <= Math.nextUp(limitMeters)

    private fun GeoCoordinate.hasValidCoordinates(): Boolean =
        latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in MIN_LATITUDE..MAX_LATITUDE &&
            longitude in MIN_LONGITUDE..MAX_LONGITUDE

    private fun RadarRecord.hasValidCoordinates(): Boolean =
        latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in MIN_LATITUDE..MAX_LATITUDE &&
            longitude in MIN_LONGITUDE..MAX_LONGITUDE

    private companion object {
        const val EARTH_RADIUS_M = 6_371_000.0
        const val MAX_CANDIDATE_DISTANCE_M = 5_000.0
        const val FALLBACK_DISTANCE_M = 500.0
        const val MIN_DIRECTIONAL_SPEED_KMH = 10f
        const val URBAN_SPEED_LIMIT_KMH = 50f
        const val URBAN_FORWARD_CONE_DEGREES = 50.0
        const val HIGHWAY_FORWARD_CONE_DEGREES = 35.0
        const val MAX_ANGULAR_PENALTY_M = 500.0
        const val FULL_CIRCLE_DEGREES = 360.0
        const val MIN_LATITUDE = -90.0
        const val MAX_LATITUDE = 90.0
        const val MIN_LONGITUDE = -180.0
        const val MAX_LONGITUDE = 180.0
    }
}
