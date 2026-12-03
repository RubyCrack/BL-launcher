package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.diagnostics.HvacSetpoint
import com.ruben.launcherruby.ui.home.dashboard.GaugeThresholds
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter

/** Only values consumed by Home participate in StateFlow equality. */
internal object HomeTelemetryUiMapper {
    fun map(state: CarState, speedKmh: Int?): TelemetryUiState {
        val status = if (state.canTimedOut && state.everReceivedCan) {
            LauncherEventBus.TelemetryStatus.TIMEOUT
        } else HomeTelemetryFormatter.resolveStatus(state)
        return TelemetryUiState(
            status = status,
            rpm = state.rpm,
            rpmText = if (state.rpm > 0) state.rpm.toString() else "--",
            rpmBorderColor = when {
                state.rpm >= GaugeThresholds.RPM_REDLINE -> 0xFFFF1744.toInt()
                state.rpm >= GaugeThresholds.RPM_YELLOW -> 0xFFFF9100.toInt()
                else -> 0x24FFFFFF
            },
            requiresWeatherFallback = state.canTimedOut,
            speed = speedKmh,
            ambientTemp = state.temperaturaExterior,
            lightsMask = state.lucesEncendidas,
            doorsMask = state.puertaAbierta,
            rangeKm = state.rangeKm,
            coolantTemp = state.coolantTemp,
            batteryVoltage = state.batteryVoltage,
            driverHvacSetpoint = state.driverHvacSetpoint
                ?: state.tempHvacConductor.takeIf { it in 10f..40f }?.let { HvacSetpoint(celsius = it) }
        )
    }
}
