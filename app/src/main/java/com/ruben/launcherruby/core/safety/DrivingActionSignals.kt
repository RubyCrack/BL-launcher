package com.ruben.launcherruby.core.safety

import android.location.Location
import android.os.SystemClock
import android.location.LocationManager
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

/** Last actual speed samples; a missing CAN frame never becomes a stopped vehicle. */
object DrivingActionSignals {
    @Volatile private var vehicle: SpeedSample? = null
    @Volatile private var gps: SpeedSample? = null
    @Volatile private var vehicleRevision: Long? = null
    private data class OtaGpsSession(val revision: Long, val startedAtMs: Long, var sample: SpeedSample? = null, var lastFixMs: Long = 0L)
    private var otaGps: OtaGpsSession? = null

    fun updateVehicle(speedKmh: Int, sampledAtMs: Long) =
        updateVehicle(speedKmh, sampledAtMs, JancarMcuEventMonitor.state.value.powerRevision)

    @Synchronized
    internal fun updateVehicle(speedKmh: Int, sampledAtMs: Long, powerRevision: Long?) {
        if (speedKmh < 0 || sampledAtMs <= 0L) return
        if (vehicle?.sampledAtMs == sampledAtMs && vehicle?.speedKmh == speedKmh) return
        val power = JancarMcuEventMonitor.state.value
        vehicleRevision = if (power.powerAwake) powerRevision else null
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

    @Synchronized
    internal fun beginOtaGps(revision: Long): Any {
        val session = OtaGpsSession(revision, SystemClock.elapsedRealtime())
        otaGps = session
        return session
    }

    @Synchronized
    internal fun endOtaGps(session: Any) {
        if (otaGps === session) otaGps = null
    }

    @Synchronized
    internal fun invalidateOtaGpsStop(session: Any) {
        val current = otaGps ?: return
        if (current !== session) return
        current.lastFixMs = SystemClock.elapsedRealtime()
        current.sample = current.sample?.takeIf { it.speedKmh > 0 }
    }

    @Suppress("DEPRECATION")
    @Synchronized
    internal fun updateOtaGps(session: Any, location: Location) {
        val current = otaGps ?: return
        if (current !== session) return
        val power = JancarMcuEventMonitor.state.value
        if (!power.powerAwake || power.powerRevision != current.revision) return
        val now = SystemClock.elapsedRealtime()
        val at = location.elapsedRealtimeNanos / 1_000_000L
        if (at <= current.lastFixMs || at < current.startedAtMs) return
        // A future or unusable newer fix revokes the preceding stop without poisoning ordering.
        current.lastFixMs = at.coerceAtMost(now)
        current.sample = current.sample?.takeIf { it.speedKmh > 0 }
        if (at !in 1..now || location.provider != LocationManager.GPS_PROVIDER ||
            location.isFromMockProvider || !location.hasSpeed()) return
        val speed = location.speed
        if (!speed.isFinite() || speed < 0f) return
        // HALs without speedAccuracy need a tight horizontal fix before a 0 m/s sample counts as stopped.
        val stopVerified = if (location.hasSpeedAccuracy()) {
            location.speedAccuracyMetersPerSecond.isFinite() && location.speedAccuracyMetersPerSecond in 0f..1f
        } else {
            location.hasAccuracy() && location.accuracy.isFinite() && location.accuracy in 0f..25f
        }
        if (speed == 0f && !stopVerified) return
        val speedKmh = if (speed == 0f) 0 else (speed * 3.6f).toInt().coerceAtLeast(1)
        current.sample = SpeedSample(speedKmh, at)
        updateGps(speedKmh, at)
    }

    @Synchronized
    internal fun isOtaStationary(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val power = JancarMcuEventMonitor.state.value
        if (!power.powerAwake) return false
        val currentVehicle = vehicle.takeIf { vehicleRevision == power.powerRevision }
        val currentGps = otaGps?.takeIf { it.revision == power.powerRevision }?.sample
        val gpsMoving = gps?.let { it.speedKmh > 0 && DrivingActionPolicy.isFresh(it, nowMs) } == true
        return !gpsMoving && DrivingActionPolicy.isStationary(currentVehicle, currentGps, nowMs)
    }

    fun currentState(nowMs: Long = SystemClock.elapsedRealtime()): DrivingState =
        DrivingActionPolicy.classify(vehicle, gps, nowMs)

    internal fun isStationary(nowMs: Long = SystemClock.elapsedRealtime()): Boolean =
        DrivingActionPolicy.isStationary(vehicle, gps, nowMs)
}
