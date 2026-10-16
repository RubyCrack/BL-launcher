package com.ruben.launcherruby.core.safety

data class GpsSpeedSnapshot(
    val lastFixAtMs: Long,
    val speedKmh: Int
) {
    companion object {
        fun from(speedMps: Float?, sampledAtMs: Long): GpsSpeedSnapshot =
            if (speedMps != null && speedMps.isFinite() && speedMps >= 0 && sampledAtMs > 0L) {
                GpsSpeedSnapshot(sampledAtMs, (speedMps * 3.6f).toInt())
            } else GpsSpeedSnapshot(0L, -1)
    }
}

