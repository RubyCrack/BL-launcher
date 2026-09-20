package com.ruben.launcherruby.ui.home.map

import android.location.Location

internal data class RadarMotionSample(
    val bearingDegrees: Float?,
    val speedKmh: Float,
)

internal object RadarMotionSampleResolver {
    fun resolve(location: Location, vehicleSpeedKmh: Float?): RadarMotionSample {
        val gpsSpeedMps = location.speed.takeIf {
            location.hasSpeed() && it.isFinite() && it >= 0f
        }
        val resolvedSpeedKmh = vehicleSpeedKmh
            ?.takeIf { it.isFinite() && it >= 0f }
            ?: gpsSpeedMps?.times(MPS_TO_KMH)
            ?: 0f
        val bearingDegrees = location.bearing.takeIf {
            location.hasBearing() &&
                it.isFinite() &&
                gpsSpeedMps != null &&
                gpsSpeedMps > MIN_MOVING_SPEED_MPS
        }
        return RadarMotionSample(
            bearingDegrees = bearingDegrees,
            speedKmh = resolvedSpeedKmh,
        )
    }

    private const val MPS_TO_KMH = 3.6f
    private const val MIN_MOVING_SPEED_MPS = 0.5f
}
