package com.ruben.launcherruby.features.maps.location

internal object LocationFusionSpeedResolver {

    fun resolve(
        canSample: SpeedSample?,
        gpsSample: SpeedSample?,
        nowMs: Long
    ): SpeedSample? {
        return canSample.takeIf { it.isFresh(SpeedSource.CAN, nowMs, CAN_SPEED_MAX_AGE_MS) }
            ?: gpsSample.takeIf { it.isFresh(SpeedSource.GPS, nowMs, GPS_SPEED_MAX_AGE_MS) }
    }

    fun gpsSampledAtMs(elapsedRealtimeNanos: Long, nowMs: Long): Long {
        if (elapsedRealtimeNanos <= 0L) return 0L
        val sampledAtMs = elapsedRealtimeNanos / NANOS_PER_MILLISECOND
        return sampledAtMs.takeIf { it in 1..nowMs } ?: 0L
    }

    private fun SpeedSample?.isFresh(
        expectedSource: SpeedSource,
        nowMs: Long,
        maxAgeMs: Long
    ): Boolean {
        val sample = this ?: return false
        val ageMs = nowMs - sample.sampledAtMs
        return sample.source == expectedSource &&
            sample.speedMps.isFinite() && sample.speedMps >= 0f &&
            ageMs in 0..maxAgeMs
    }

    private const val CAN_SPEED_MAX_AGE_MS = 1_500L
    private const val GPS_SPEED_MAX_AGE_MS = 2_000L
    private const val NANOS_PER_MILLISECOND = 1_000_000L
}
