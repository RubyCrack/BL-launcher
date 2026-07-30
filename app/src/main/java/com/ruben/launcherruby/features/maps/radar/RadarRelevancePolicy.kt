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

        var nearest: Candidate? = null
        var nearestFallback: Candidate? = null
        var bestForward: Candidate? = null

        for (record in records) {
            if (!record.hasValidCoordinates()) continue
            val geometry = geometry(origin, record)
            if (!isWithinDistanceLimit(geometry.distanceMeters, MAX_CANDIDATE_DISTANCE_M)) continue

            val candidate = Candidate(record, geometry.distanceMeters)
            if (!headingReliable) {
                if (candidate.isNearerThan(nearest)) nearest = candidate
                continue
            }

            val angularDelta = angularDistanceDegrees(geometry.initialBearingDegrees, normalizedBearing)
            if (angularDelta <= coneDegrees) {
                val angularPenalty = angularDelta / coneDegrees * MAX_ANGULAR_PENALTY_M
                val forward = candidate.copy(score = geometry.distanceMeters + angularPenalty)
                if (forward.isBetterForwardThan(bestForward)) bestForward = forward
            } else if (
                isWithinDistanceLimit(geometry.distanceMeters, FALLBACK_DISTANCE_M) &&
                candidate.isNearerThan(nearestFallback)
            ) {
                nearestFallback = candidate
            }
        }

        val ahead = headingReliable && bestForward != null
        val selected = if (ahead) bestForward else if (headingReliable) nearestFallback else nearest
        return selected?.let {
            RadarSelection(
                record = it.record,
                distanceMeters = it.distanceMeters.toFloat(),
                ahead = ahead
            )
        }
    }

    private fun Candidate.isNearerThan(other: Candidate?): Boolean =
        other == null ||
            distanceMeters < other.distanceMeters ||
            (distanceMeters == other.distanceMeters && record.id < other.record.id)

    private fun Candidate.isBetterForwardThan(other: Candidate?): Boolean =
        other == null ||
            score < other.score ||
            (score == other.score && distanceMeters < other.distanceMeters) ||
            (score == other.score && distanceMeters == other.distanceMeters && record.id < other.record.id)

    private fun geometry(origin: GeoCoordinate, record: RadarRecord): Geometry {
        val originLatitude = Math.toRadians(origin.latitude)
        val targetLatitude = Math.toRadians(record.latitude)
        val longitudeDelta = Math.toRadians(record.longitude - origin.longitude)
        val latitudeDelta = targetLatitude - originLatitude

        val haversineLatitude = sin(latitudeDelta / 2.0)
        val haversineLongitude = sin(longitudeDelta / 2.0)
        val haversine = haversineLatitude * haversineLatitude +
            cos(originLatitude) * cos(targetLatitude) *
            haversineLongitude * haversineLongitude
        val angularDistance = 2.0 * atan2(sqrt(haversine), sqrt((1.0 - haversine).coerceAtLeast(0.0)))

        val y = sin(longitudeDelta) * cos(targetLatitude)
        val x = cos(originLatitude) * sin(targetLatitude) -
            sin(originLatitude) * cos(targetLatitude) * cos(longitudeDelta)
        return Geometry(
            distanceMeters = EARTH_RADIUS_M * angularDistance,
            initialBearingDegrees = normalizeDegrees(Math.toDegrees(atan2(y, x)))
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

    private data class Geometry(
        val distanceMeters: Double,
        val initialBearingDegrees: Double
    )

    private data class Candidate(
        val record: RadarRecord,
        val distanceMeters: Double,
        val score: Double = distanceMeters
    )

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
