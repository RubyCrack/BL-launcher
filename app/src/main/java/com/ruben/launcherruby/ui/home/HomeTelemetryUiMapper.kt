package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.ui.home.dashboard.GaugeThresholds
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter

/** Only values consumed by Home participate in StateFlow equality. */
internal object HomeTelemetryUiMapper {
    fun map(state: CarState, speedKmh: Int?, previous: TelemetryUiState = TelemetryUiState()): TelemetryUiState {
        val status = if (state.timeout && (state.everReceivedCan || state.everReceivedObd)) {
            LauncherEventBus.TelemetryStatus.TIMEOUT
        } else HomeTelemetryFormatter.resolveStatus(state)
        val boostUnchanged = state.turboBoost == previous.turboBoost ||
            (state.turboBoost.isNaN() && previous.turboBoost.isNaN())
        return TelemetryUiState(
            status = status,
            rpm = state.rpm,
            rpmText = if (state.rpm > 0) state.rpm.toString() else "--",
            rpmBorderColor = when {
                state.rpm >= GaugeThresholds.RPM_REDLINE -> 0xFFFF1744.toInt()
                state.rpm >= GaugeThresholds.RPM_YELLOW -> 0xFFFF9100.toInt()
                else -> 0x33FFFFFF
            },
            boostText = if (boostUnchanged) previous.boostText else HomeTelemetryFormatter.formatBoost(state.turboBoost),
            requiresWeatherFallback = state.timeout,
            speed = speedKmh,
            ambientTemp = state.temperaturaExterior,
            lightsMask = state.lucesEncendidas,
            doorsMask = state.puertaAbierta,
            rangeKm = state.rangeKm,
            turboBoost = state.turboBoost,
            coolantTemp = state.coolantTemp,
            engineLoad = state.engineLoad,
            intakeTemp = state.intakeTemp,
            batteryVoltage = state.batteryVoltage,
            oilTemp = state.oilTemp,
            throttlePosition = state.throttlePosition,
            mapPressure = state.mapPressure,
            avgConsumption = state.avgConsumption
        )
    }
}
