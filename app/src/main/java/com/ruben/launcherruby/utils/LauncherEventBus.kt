package com.ruben.launcherruby.utils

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
        val thermalTempC: Int? = null
    )

    private val _health = MutableStateFlow(HealthState())
    val health: StateFlow<HealthState> = _health.asStateFlow()

    fun updateTelemetry(status: TelemetryStatus) {
        val previous = _health.value
        val now = android.os.SystemClock.elapsedRealtime()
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
}
