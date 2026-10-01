package com.ruben.launcherruby.features.maps.radar

internal class RadarCacheProbePolicy {
    private data class Anchor(val latitude: Double, val longitude: Double)

    private var activeZoneAnchor: Anchor? = null
    private var lastMissLocation: Anchor? = null

    fun shouldProbe(latitude: Double, longitude: Double): Boolean {
        if (!latitude.isFinite() || !longitude.isFinite()) return false
        activeZoneAnchor?.let { anchor ->
            if (
                radarDistanceMeters(latitude, longitude, anchor.latitude, anchor.longitude) <=
                RadarCacheStore.ELIGIBILITY_DISTANCE_M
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

    fun recordHit(anchorLatitude: Double, anchorLongitude: Double) {
        activeZoneAnchor = Anchor(anchorLatitude, anchorLongitude)
        lastMissLocation = null
    }

    fun recordMiss(latitude: Double, longitude: Double) {
        activeZoneAnchor = null
        lastMissLocation = Anchor(latitude, longitude)
    }

    fun reset() {
        activeZoneAnchor = null
        lastMissLocation = null
    }

    private companion object {
        const val MISS_RETRY_DISTANCE_M = 1_000.0
    }
}


