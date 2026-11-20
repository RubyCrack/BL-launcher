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

        val normalizedFromBearing = GeoMath.wrap360(fromBearing)
        val bearingDelta = GeoMath.shortestAngleDelta(normalizedFromBearing, toBearing)
        val bearing = GeoMath.wrap360(normalizedFromBearing + bearingDelta * fraction)

        output.latitude = latitude
        output.longitude = longitude
        output.bearing = bearing
        output.updatePosition = willUpdatePosition(
            latitude,
            longitude,
            lastRenderedLatitude,
            lastRenderedLongitude
        )
        output.updateBearing = abs(GeoMath.shortestAngleDelta(lastRenderedBearing, bearing)) >= rotationThresholdDegrees
    }
}
