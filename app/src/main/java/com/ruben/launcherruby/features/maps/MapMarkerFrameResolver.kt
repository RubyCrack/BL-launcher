package com.ruben.launcherruby.features.maps

import kotlin.math.abs
import kotlin.math.min

internal class MapMarkerFrame {
    var latitude: Double = 0.0
    var longitude: Double = 0.0
    var bearing: Float = 0f
    var updatePosition: Boolean = false
    var updateBearing: Boolean = false
}

/** Pure interpolation and write-throttling policy for a map marker frame. */
internal class MapMarkerFrameResolver(
    private val rotationThresholdDegrees: Float,
    private val movementThresholdDegrees: Double
) {
    fun shouldRenderFraction(lastFraction: Float, fraction: Float, minDelta: Float): Boolean =
        fraction >= 1f || fraction - lastFraction >= minDelta

    fun willUpdatePosition(
        latitude: Double,
        longitude: Double,
        lastRenderedLatitude: Double,
        lastRenderedLongitude: Double
    ): Boolean =
        abs(latitude - lastRenderedLatitude) +
            abs(longitude - lastRenderedLongitude) > movementThresholdDegrees

    @Suppress("LongParameterList")
    fun resolveInto(
        output: MapMarkerFrame,
        fromLatitude: Double,
        fromLongitude: Double,
        toLatitude: Double,
        toLongitude: Double,
        fromBearing: Float,
        toBearing: Float,
        fraction: Float,
        lastRenderedBearing: Float,
        lastRenderedLatitude: Double,
        lastRenderedLongitude: Double
    ) {
        val latitude = fromLatitude + (toLatitude - fromLatitude) * fraction
        val longitude = fromLongitude + (toLongitude - fromLongitude) * fraction

        val normalizedFromBearing = normalizeBearing(fromBearing)
        val normalizedToBearing = normalizeBearing(toBearing)
        var bearingDelta = normalizedToBearing - normalizedFromBearing
        if (bearingDelta > 180f) bearingDelta -= 360f
        if (bearingDelta < -180f) bearingDelta += 360f
        val bearing = normalizeBearing(normalizedFromBearing + bearingDelta * fraction)

        output.latitude = latitude
        output.longitude = longitude
        output.bearing = bearing
        output.updatePosition = willUpdatePosition(
            latitude,
            longitude,
            lastRenderedLatitude,
            lastRenderedLongitude
        )
        output.updateBearing = angularDistance(bearing, lastRenderedBearing) >= rotationThresholdDegrees
    }

    private fun normalizeBearing(bearing: Float): Float =
        ((bearing % FULL_ROTATION_DEGREES) + FULL_ROTATION_DEGREES) % FULL_ROTATION_DEGREES

    private fun angularDistance(firstBearing: Float, secondBearing: Float): Float {
        val difference = abs(normalizeBearing(firstBearing) - normalizeBearing(secondBearing))
        return min(difference, FULL_ROTATION_DEGREES - difference)
    }

    private companion object {
        private const val FULL_ROTATION_DEGREES = 360f
    }
}
