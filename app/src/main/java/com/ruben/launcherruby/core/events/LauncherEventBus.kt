package com.ruben.launcherruby.core.events

import android.location.Location
import android.os.SystemClock
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object LauncherEventBus {

    enum class TelemetryStatus {
        UNKNOWN,
        CANBUS,
        TORQUE,
        HYBRID,
        TIMEOUT
    }

    data class HealthState(
        val telemetryStatus: TelemetryStatus = TelemetryStatus.UNKNOWN,
        val telemetryDetail: String = "--",
        val lastTelemetryAtMs: Long = 0L,
        val thermalLevel: ThermalLevel = ThermalLevel.NORMAL,
        val thermalActive: Boolean = false,
        val thermalTempC: Int? = null,
        val lastGpsFixAtMs: Long = 0L,
        val lastGpsAccuracyM: Float? = null,
        val lastGpsProvider: String? = null,
        // Velocidad GPS en km/h para reducir movimiento decorativo cuando no hay CAN/OBD.
        val lastGpsSpeedKmh: Int = -1
    )

    private val _health = MutableStateFlow(HealthState())
    val health: StateFlow<HealthState> = _health.asStateFlow()

    fun updateTelemetry(status: TelemetryStatus, detail: String = "--") {
        _health.update { previous ->
            val now = SystemClock.elapsedRealtime()
            val statusChanged = previous.telemetryStatus != status
            val detailChanged = previous.telemetryDetail != detail
            val shouldRefreshTimestamp =
                status != TelemetryStatus.TIMEOUT &&
                        now - previous.lastTelemetryAtMs >= TELEMETRY_TIMESTAMP_THROTTLE_MS
            if (!statusChanged && !detailChanged && !shouldRefreshTimestamp) return@update previous

            previous.copy(
                telemetryStatus = status,
                telemetryDetail = detail,
                lastTelemetryAtMs = if (statusChanged || shouldRefreshTimestamp) now else previous.lastTelemetryAtMs
            )
        }
    }

    fun updateThermal(level: ThermalLevel, tempC: Int?) {
        _health.update { previous ->
            val active = level == ThermalLevel.HOT
            // FIX: evita copy() y emisión si el estado no cambió.
            // En hardware con thermal throttling frecuente este callback puede dispararse
            // repetidamente con los mismos valores, generando copies y GC pressure innecesarios.
            if (previous.thermalLevel == level && previous.thermalTempC == tempC) return@update previous
            previous.copy(
                thermalLevel = level,
                thermalActive = active,
                thermalTempC = tempC
            )
        }
    }

    /** Returns true only when this measurement wins global GPS admission. */
    fun updateGps(location: Location): Boolean {
        val now = SystemClock.elapsedRealtime()
        val sampledAtMs = location.elapsedRealtimeNanos / 1_000_000L
        if (sampledAtMs !in 1..now) return false
        val speed = GpsSpeedSnapshot.from(location.takeIf { it.hasSpeed() }?.speed, sampledAtMs)
        val accuracy = location.takeIf { it.hasAccuracy() }?.accuracy
        val provider = location.provider
        while (true) {
            val previous = _health.value
            if (sampledAtMs <= previous.lastGpsFixAtMs) return false
            val next = previous.copy(
                lastGpsFixAtMs = sampledAtMs,
                lastGpsAccuracyM = accuracy,
                lastGpsProvider = provider,
                lastGpsSpeedKmh = speed.speedKmh
            )
            if (_health.compareAndSet(previous, next)) break
        }
        if (speed.lastFixAtMs > 0L) {
            DrivingActionSignals.updateGps(speed.speedKmh, speed.lastFixAtMs)
        }
        return true
    }

    private const val TELEMETRY_TIMESTAMP_THROTTLE_MS = 1_000L

}
