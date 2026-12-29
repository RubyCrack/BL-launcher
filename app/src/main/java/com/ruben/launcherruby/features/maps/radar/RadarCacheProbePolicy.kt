package com.ruben.launcherruby.features.maps.radar

internal class RadarCacheProbePolicy {
    private data class Anchor(val latitude: Double, val longitude: Double)

    // Tracks the center of the last assembled coverage window, not the nearest zone anchor.
    private var lastCoverageCenter: Anchor? = null
    private var lastMissLocation: Anchor? = null

    fun shouldProbe(latitude: Double, longitude: Double): Boolean {
        if (!latitude.isFinite() || !longitude.isFinite()) return false
        lastCoverageCenter?.let { center ->
            if (
                radarDistanceMeters(latitude, longitude, center.latitude, center.longitude) <
                RADAR_QUERY_RADIUS_METERS - RADAR_LOOKAHEAD_M
            ) {
                return false
            }
        }
        lastMissLocation?.let { miss ->
            if (
                radarDistanceMeters(latitude, longitude, miss.latitude, miss.longitude) <
                MISS_RETRY_DISTANCE_M
            ) {
                return false
            }
        }
        return true
    }

    fun recordHit(probeLatitude: Double, probeLongitude: Double) {
        lastCoverageCenter = Anchor(probeLatitude, probeLongitude)
        lastMissLocation = null
    }

    fun recordMiss(latitude: Double, longitude: Double) {
        lastCoverageCenter = null
        lastMissLocation = Anchor(latitude, longitude)
    }

    fun reset() {
        lastCoverageCenter = null
        lastMissLocation = null
    }

    private companion object {
        const val MISS_RETRY_DISTANCE_M = 1_000.0
    }
}


