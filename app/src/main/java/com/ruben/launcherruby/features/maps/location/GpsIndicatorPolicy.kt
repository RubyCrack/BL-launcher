package com.ruben.launcherruby.features.maps.location

enum class GpsIndicatorState { DISABLED, WAITING, WEAK, LOCKED }

internal object GpsIndicatorPolicy {
    fun resolve(
        enabledByUser: Boolean,
        providerEnabled: Boolean,
        lastFixAtMs: Long,
        nowMs: Long,
        recentWindowMs: Long,
        quality: GnssFixQuality?
    ): GpsIndicatorState {
        if (!enabledByUser || !providerEnabled) return GpsIndicatorState.DISABLED

        val ageMs = nowMs - lastFixAtMs
        if (lastFixAtMs <= 0L || ageMs !in 0L..recentWindowMs) {
            return GpsIndicatorState.WAITING
        }

        return when (quality) {
            GnssFixQuality.WEAK -> GpsIndicatorState.WEAK
            GnssFixQuality.SEARCHING -> GpsIndicatorState.WAITING
            GnssFixQuality.LOCKED, null -> GpsIndicatorState.LOCKED
        }
    }
}
