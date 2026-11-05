package com.ruben.launcherruby.core.safety

import android.os.SystemClock

/** Last actual speed samples; a missing CAN frame never becomes a stopped vehicle. */
object DrivingActionSignals {
    @Volatile private var vehicle: SpeedSample? = null
    @Volatile private var gps: SpeedSample? = null

    fun updateVehicle(speedKmh: Int, sampledAtMs: Long) {
        if (speedKmh < 0 || sampledAtMs <= 0L) return
        if (vehicle?.sampledAtMs == sampledAtMs && vehicle?.speedKmh == speedKmh) return
        vehicle = SpeedSample(speedKmh, sampledAtMs)
    }

    fun updateGps(speedKmh: Int, sampledAtMs: Long) {
        if (speedKmh < 0 || sampledAtMs <= 0L) return
        if (sampledAtMs <= (gps?.sampledAtMs ?: 0L)) return
        gps = SpeedSample(speedKmh, sampledAtMs)
    }

    fun currentState(nowMs: Long = SystemClock.elapsedRealtime()): DrivingState =
        DrivingActionPolicy.classify(vehicle, gps, nowMs)

    internal fun isStationary(nowMs: Long = SystemClock.elapsedRealtime()): Boolean =
        DrivingActionPolicy.isStationary(vehicle, gps, nowMs)
}
