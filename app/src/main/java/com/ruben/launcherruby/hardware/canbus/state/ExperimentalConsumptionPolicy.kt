package com.ruben.launcherruby.hardware.canbus.state

/** Experimental hypothesis only: raw PSA fuel is L/h, not a calibrated consumption PID. */
internal object ExperimentalConsumptionPolicy {
    fun confirmed(value: Float, sampledAtMs: Long, nowMs: Long): Float? = value.takeIf {
        it.isFinite() && it >= 0f && sampledAtMs in 1..nowMs && nowMs - sampledAtMs <= 5_000L
    }

    fun estimate(rawFuel: Float, fuelAtMs: Long, speedKmh: Int, speedAtMs: Long, nowMs: Long): Float? {
        fun fresh(at: Long) = at in 1..nowMs && nowMs - at <= 5_000L
        if (!rawFuel.isFinite() || rawFuel < 0f || speedKmh < 5 ||
            !fresh(fuelAtMs) || !fresh(speedAtMs) || kotlin.math.abs(fuelAtMs - speedAtMs) > 2_000L
        ) return null
        return (rawFuel * 100f / speedKmh).takeIf { it.isFinite() }
    }
}
