package com.ruben.launcherruby.features.maps.location

internal object LocationFusionSpeedResolver {

    fun resolve(
        canSpeedKmh: Int?,
        gpsSample: SpeedSample?,
        nowMs: Long
    ): SpeedSample? {
        if (canSpeedKmh != null && canSpeedKmh > 0) {
            return SpeedSample(
                speedMps = canSpeedKmh / 3.6f,
                source = SpeedSource.CAN,
                sampledAtMs = nowMs
            )
        }

        val sample = gpsSample ?: return null
        val ageMs = nowMs - sample.sampledAtMs
        return sample.takeIf {
            it.source == SpeedSource.GPS &&
                it.speedMps >= 0f &&
                ageMs in 0..GPS_SPEED_MAX_AGE_MS
        }
    }

    private const val GPS_SPEED_MAX_AGE_MS = 2_000L
}
