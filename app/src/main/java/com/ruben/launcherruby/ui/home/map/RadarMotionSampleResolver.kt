package com.ruben.launcherruby.ui.home.map

import android.location.Location
import com.ruben.launcherruby.features.maps.location.movingGpsBearing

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
        return RadarMotionSample(
            bearingDegrees = location.movingGpsBearing(),
            speedKmh = resolvedSpeedKmh,
        )
    }

    private const val MPS_TO_KMH = 3.6f
}
