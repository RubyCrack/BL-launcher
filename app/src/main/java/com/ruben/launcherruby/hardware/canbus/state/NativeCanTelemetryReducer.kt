package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.MAX_RANGE_KM
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState

internal object NativeCanTelemetryReducer {
    data class Result(
        val state: CarState
    )

    fun reduce(
        state: CarState,
        sample: NativeCanState,
        acceptSpeed: Boolean = sample.speed >= 0,
        acceptRpm: Boolean = sample.rpm >= 0,
        acceptAmbient: Boolean = true,
        acceptLights: Boolean = true
    ): Result? {
        val ambient = sample.ambientTemp.takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C }
        val hasDriveData = sample.rpm != CarTelemetryManager.UNKNOWN_INT ||
            sample.speed != CarTelemetryManager.UNKNOWN_INT
        val hasLights = sample.leftTurn != CarTelemetryManager.UNKNOWN_INT ||
            sample.rightTurn != CarTelemetryManager.UNKNOWN_INT ||
            sample.hazard != CarTelemetryManager.UNKNOWN_INT
        val hasAnyData = hasDriveData ||
            sample.rangeKm in 0..MAX_RANGE_KM ||
            ambient != null ||
            sample.coolantTemp != CarTelemetryManager.UNKNOWN_INT ||
            hasLights
        if (!hasAnyData) return null

        val coolantTemp = sample.coolantTemp
            .takeIf { it != CarTelemetryManager.UNKNOWN_INT }
            ?: state.coolantTemp
        val exterior = when {
            acceptAmbient && ambient != null -> ambient
            !acceptAmbient && state.nativeAmbientAtMs > 0L -> CarTelemetryManager.UNKNOWN_INT
            else -> state.temperaturaExterior
        }
        return Result(
            state = state.copy(
                canRpm = sample.rpm.takeIf { acceptRpm } ?: state.canRpm,
                canSpeed = sample.speed.takeIf { acceptSpeed } ?: state.canSpeed,
                temperaturaExterior = exterior,
                icarAmbientAtMs = if (acceptAmbient && ambient != null) 0L else state.icarAmbientAtMs,
                nativeAmbientAtMs = if (!acceptAmbient) 0L else if (ambient != null)
                    sample.lastAmbientAtMs else state.nativeAmbientAtMs,
                // AutoAI reports indicators here, not dipped-beam headlights.
                lucesEncendidas = state.lucesEncendidas,
                lightMask = if (acceptLights) lightMask(sample, state.lightMask) else state.lightMask,
                coolantTemp = coolantTemp,
                canTimedOut = false,
                everReceivedCan = true
            )
        )
    }

    fun rangeKm(sample: NativeCanState): Int =
        sample.rangeKm.takeIf { it in 0..MAX_RANGE_KM } ?: CarTelemetryManager.UNKNOWN_INT

    fun lightMask(sample: NativeCanState, fallback: Int): Int {
        if (
            sample.leftTurn == CarTelemetryManager.UNKNOWN_INT &&
            sample.rightTurn == CarTelemetryManager.UNKNOWN_INT &&
            sample.hazard == CarTelemetryManager.UNKNOWN_INT
        ) return fallback

        var mask = 0
        if (sample.leftTurn > 0) mask = mask or CarTelemetryManager.LIGHT_MASK_LEFT
        if (sample.rightTurn > 0) mask = mask or CarTelemetryManager.LIGHT_MASK_RIGHT
        if (sample.hazard > 0) mask = mask or CarTelemetryManager.LIGHT_MASK_HAZARD
        return mask
    }

    private const val EXTERIOR_TEMP_MIN_C = -45
    private const val EXTERIOR_TEMP_MAX_C = 65
}
