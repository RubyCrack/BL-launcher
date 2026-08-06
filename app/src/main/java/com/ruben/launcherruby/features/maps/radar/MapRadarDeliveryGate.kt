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

internal class MapRadarDeliveryGate {
    internal data class DeliveryToken(
        val source: Source,
        val generation: Long,
        val networkRevision: Long
    )

    internal enum class Source {
        CACHE,
        NETWORK
    }

    private var enabled = false
    private var released = false
    private var generation = 0L
    private var networkRevision = 0L

    fun enable() {
        if (!released) enabled = true
    }

    fun disable() {
        enabled = false
        generation++
    }

    fun release() {
        released = true
        disable()
    }

    fun replaceMap() {
        generation++
        networkRevision = 0L
    }

    fun newCacheRequest(): DeliveryToken? = newRequest(Source.CACHE)

    fun newNetworkRequest(): DeliveryToken? = newRequest(Source.NETWORK)

    fun acceptCache(token: DeliveryToken): Boolean =
        token.source == Source.CACHE &&
            acceptsLifecycle(token) &&
            token.networkRevision == networkRevision

    fun acceptNetworkSuccess(token: DeliveryToken): Boolean {
        if (token.source != Source.NETWORK || !acceptsLifecycle(token)) return false
        networkRevision++
        return true
    }

    fun acceptNetworkFailure(token: DeliveryToken): Boolean =
        token.source == Source.NETWORK && acceptsLifecycle(token)

    private fun newRequest(source: Source): DeliveryToken? =
        if (enabled && !released) {
            DeliveryToken(source, generation, networkRevision)
        } else {
            null
        }

    private fun acceptsLifecycle(token: DeliveryToken): Boolean =
        enabled && !released && token.generation == generation
}
