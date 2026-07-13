package com.ruben.launcherruby.features.maps

import kotlin.math.abs

internal data class MapMarkerFrame(
    val latitude: Double,
    val longitude: Double,
    val bearing: Float,
    val updatePosition: Boolean,
    val updateBearing: Boolean
)

/** Pure interpolation and write-throttling policy for a map marker frame. */
internal class MapMarkerFrameResolver(
    private val rotationThresholdDegrees: Float,
    private val movementThresholdDegrees: Double
) {
    fun shouldRenderFraction(lastFraction: Float, fraction: Float, minDelta: Float): Boolean =
        fraction >= 1f || fraction - lastFraction >= minDelta

    @Suppress("LongParameterList")
    fun resolve(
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
    ): MapMarkerFrame {
        val latitude = fromLatitude + (toLatitude - fromLatitude) * fraction
        val longitude = fromLongitude + (toLongitude - fromLongitude) * fraction

        var bearingDelta = toBearing - fromBearing
        if (bearingDelta > 180f) bearingDelta -= 360f
        if (bearingDelta < -180f) bearingDelta += 360f
        val bearing = fromBearing + bearingDelta * fraction

        return MapMarkerFrame(
            latitude = latitude,
            longitude = longitude,
            bearing = bearing,
            updatePosition = abs(latitude - lastRenderedLatitude) +
                abs(longitude - lastRenderedLongitude) > movementThresholdDegrees,
            updateBearing = abs(bearing - lastRenderedBearing) >= rotationThresholdDegrees
        )
    }
}
