package com.ruben.launcherruby.core.safety

data class SpeedSample(val speedKmh: Int, val sampledAtMs: Long)

enum class DrivingState { MOVING, STOPPED, UNKNOWN }

object DrivingActionPolicy {
    private const val MAX_AGE_MS = 5_000L
    private const val MOVING_ABOVE_KMH = 2

    fun classify(vehicle: SpeedSample?, gps: SpeedSample?, nowMs: Long): DrivingState {
        val fresh = freshSamples(vehicle, gps, nowMs)
        return when {
            fresh.any { it.speedKmh > MOVING_ABOVE_KMH } -> DrivingState.MOVING
            fresh.isNotEmpty() -> DrivingState.STOPPED
            else -> DrivingState.UNKNOWN
        }
    }

    internal fun isStationary(vehicle: SpeedSample?, gps: SpeedSample?, nowMs: Long): Boolean =
        freshSamples(vehicle, gps, nowMs).let { samples ->
            samples.isNotEmpty() && samples.all { it.speedKmh == 0 }
        }

    internal fun isFresh(sample: SpeedSample, nowMs: Long): Boolean =
        sample.speedKmh >= 0 && sample.sampledAtMs in 1..nowMs &&
            nowMs - sample.sampledAtMs <= MAX_AGE_MS

    private fun freshSamples(vehicle: SpeedSample?, gps: SpeedSample?, nowMs: Long) =
        listOfNotNull(vehicle, gps).filter { isFresh(it, nowMs) }
}
