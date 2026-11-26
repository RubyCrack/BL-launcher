package com.ruben.launcherruby.core.safety

import android.location.Location
import android.os.SystemClock

/** Last actual speed samples; a missing CAN frame never becomes a stopped vehicle. */
object DrivingActionSignals {
    @Volatile private var vehicle: SpeedSample? = null
    @Volatile private var gps: SpeedSample? = null
    @Synchronized
    fun updateVehicle(speedKmh: Int, sampledAtMs: Long) {
        if (speedKmh < 0 || sampledAtMs <= 0L) return
        if (vehicle?.sampledAtMs == sampledAtMs && vehicle?.speedKmh == speedKmh) return
        vehicle = SpeedSample(speedKmh, sampledAtMs)
    }

    @Synchronized
    fun updateGps(speedKmh: Int, sampledAtMs: Long) {
        if (speedKmh < 0 || sampledAtMs <= 0L) return
        if (sampledAtMs <= (gps?.sampledAtMs ?: 0L)) return
        gps = SpeedSample(speedKmh, sampledAtMs)
    }

    @Suppress("DEPRECATION")
    internal fun updateGps(location: Location) {
        if (!location.hasSpeed() || location.isFromMockProvider) return
        val speedMps = location.speed
        val sampledAtMs = location.elapsedRealtimeNanos / 1_000_000L
        if (!speedMps.isFinite() || speedMps < 0f || sampledAtMs !in 1..SystemClock.elapsedRealtime()) return
        // Rounding down to the display speed must not turn slow movement into a verified stop.
        val speedKmh = if (speedMps == 0f) 0 else (speedMps * 3.6f).toInt().coerceAtLeast(1)
        updateGps(speedKmh, sampledAtMs)
    }

    fun currentState(nowMs: Long = SystemClock.elapsedRealtime()): DrivingState =
        DrivingActionPolicy.classify(vehicle, gps, nowMs)

    internal fun isStationary(nowMs: Long = SystemClock.elapsedRealtime()): Boolean =
        DrivingActionPolicy.isStationary(vehicle, gps, nowMs)
}
