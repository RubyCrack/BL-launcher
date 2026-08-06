package com.ruben.launcherruby.features.maps

import kotlin.math.abs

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

        var bearingDelta = toBearing - fromBearing
        if (bearingDelta > 180f) bearingDelta -= 360f
        if (bearingDelta < -180f) bearingDelta += 360f
        val bearing = fromBearing + bearingDelta * fraction

        output.latitude = latitude
        output.longitude = longitude
        output.bearing = bearing
        output.updatePosition = willUpdatePosition(
            latitude,
            longitude,
            lastRenderedLatitude,
            lastRenderedLongitude
        )
        output.updateBearing = abs(bearing - lastRenderedBearing) >= rotationThresholdDegrees
    }
}
