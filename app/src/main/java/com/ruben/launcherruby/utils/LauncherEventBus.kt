package com.ruben.launcherruby.utils

import android.location.Location
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
        val lastTelemetryAtMs: Long = 0L,
        val thermalActive: Boolean = false,
        val thermalTempC: Int? = null,
        val lastGpsFixAtMs: Long = 0L,
        val lastGpsAccuracyM: Float? = null,
        val lastGpsProvider: String? = null
    )

    private val _health = MutableStateFlow(HealthState())
    val health: StateFlow<HealthState> = _health.asStateFlow()

    fun updateTelemetry(status: TelemetryStatus) {
        val previous = _health.value
        val now = SystemClock.elapsedRealtime()
        _health.value = previous.copy(
            telemetryStatus = status,
            lastTelemetryAtMs = if (status == TelemetryStatus.TIMEOUT) previous.lastTelemetryAtMs else now
        )
    }

    fun updateThermal(active: Boolean, tempC: Int?) {
        _health.value = _health.value.copy(
            thermalActive = active,
            thermalTempC = tempC
        )
    }

    fun updateGps(location: Location) {
        _health.value = _health.value.copy(
            lastGpsFixAtMs = SystemClock.elapsedRealtime(),
            lastGpsAccuracyM = location.takeIf { it.hasAccuracy() }?.accuracy,
            lastGpsProvider = location.provider
        )
    }
}
