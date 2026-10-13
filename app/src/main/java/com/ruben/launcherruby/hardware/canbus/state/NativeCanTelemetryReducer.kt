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
        acceptRpm: Boolean = sample.rpm >= 0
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
        return Result(
            state = state.copy(
                canRpm = sample.rpm.takeIf { acceptRpm } ?: state.canRpm,
                canSpeed = sample.speed.takeIf { acceptSpeed } ?: state.canSpeed,
                rangeKm = sample.rangeKm.takeIf { it in RANGE_KM_MIN..RANGE_KM_MAX } ?: state.rangeKm,
                temperaturaExterior = sample.ambientTemp
                    .takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C }
                    ?: state.temperaturaExterior,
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
