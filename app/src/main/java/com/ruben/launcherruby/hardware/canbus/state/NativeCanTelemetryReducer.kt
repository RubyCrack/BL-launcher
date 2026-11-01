package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState

internal object NativeCanTelemetryReducer {
    data class Result(
        val state: CarState,
        val hasDriveData: Boolean
    )

    fun reduce(
        state: CarState,
        sample: NativeCanState,
        obdCoolantFresh: Boolean = !state.obdTimedOut,
        acceptSpeed: Boolean = sample.speed >= 0,
        acceptRpm: Boolean = sample.rpm >= 0,
        acceptAmbient: Boolean = true
    ): Result? {
        val hasDriveData = sample.rpm != CarTelemetryManager.UNKNOWN_INT ||
            sample.speed != CarTelemetryManager.UNKNOWN_INT
        val hasAnyData = hasDriveData ||
            sample.rangeKm != CarTelemetryManager.UNKNOWN_INT ||
            sample.ambientTemp != CarTelemetryManager.UNKNOWN_INT ||
            sample.coolantTemp != CarTelemetryManager.UNKNOWN_INT
        if (!hasAnyData) return null

        val coolantTemp = sample.coolantTemp
            .takeIf { !obdCoolantFresh && it != CarTelemetryManager.UNKNOWN_INT }
            ?: state.coolantTemp
        val ambient = sample.ambientTemp.takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C }
        val exterior = when {
            acceptAmbient && ambient != null -> ambient
            !acceptAmbient && state.nativeAmbientAtMs > 0L -> CarTelemetryManager.UNKNOWN_INT
            else -> state.temperaturaExterior
        }
        return Result(
            state = state.copy(
                canRpm = sample.rpm.takeIf { acceptRpm } ?: state.canRpm,
                canSpeed = sample.speed.takeIf { acceptSpeed } ?: state.canSpeed,
                rangeKm = sample.rangeKm.takeIf { it in RANGE_KM_MIN..RANGE_KM_MAX } ?: state.rangeKm,
                temperaturaExterior = exterior,
                nativeAmbientAtMs = if (!acceptAmbient) 0L else if (ambient != null)
                    sample.lastAmbientAtMs else state.nativeAmbientAtMs,
                // AutoAI reports indicators here, not dipped-beam headlights.
                lucesEncendidas = state.lucesEncendidas,
                lightMask = buildLightMask(sample, state.lightMask),
                coolantTemp = coolantTemp,
                canTimedOut = false,
                everReceivedCan = true
            ),
            hasDriveData = hasDriveData
        )
    }

    private fun buildLightMask(sample: NativeCanState, fallback: Int): Int {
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
    private const val RANGE_KM_MIN = 0
    private const val RANGE_KM_MAX = 2_000
}
