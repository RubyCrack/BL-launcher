package com.ruben.launcherruby.features.maps.location

/** A received callback cannot make an old or repeated measurement fresh. */
internal class GpsFixAdmissionGate {
    private var lastSampleAtMs = 0L

    fun accepts(sampledAtMs: Long, nowMs: Long): Boolean {
        if (sampledAtMs <= lastSampleAtMs || sampledAtMs !in 1..nowMs ||
            nowMs - sampledAtMs > MAX_FIX_AGE_MS
        ) return false
        lastSampleAtMs = sampledAtMs
        return true
    }

    companion object {
        const val MAX_FIX_AGE_MS = 15_000L
    }
}
