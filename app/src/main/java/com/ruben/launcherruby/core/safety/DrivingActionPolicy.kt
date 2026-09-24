package com.ruben.launcherruby.core.safety

data class SpeedSample(val speedKmh: Int, val sampledAtMs: Long)

enum class DrivingState { MOVING, STOPPED, UNKNOWN }

object DrivingActionPolicy {
    private const val MAX_AGE_MS = 5_000L
    private const val MOVING_ABOVE_KMH = 2

    fun classify(vehicle: SpeedSample?, gps: SpeedSample?, nowMs: Long): DrivingState {
        val fresh = listOfNotNull(vehicle, gps).filter { sample ->
            sample.speedKmh >= 0 && sample.sampledAtMs in 1..nowMs &&
                nowMs - sample.sampledAtMs <= MAX_AGE_MS
        }
        return when {
            fresh.any { it.speedKmh > MOVING_ABOVE_KMH } -> DrivingState.MOVING
            fresh.isNotEmpty() -> DrivingState.STOPPED
            else -> DrivingState.UNKNOWN
        }
    }
}
