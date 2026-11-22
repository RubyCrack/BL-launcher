package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
import com.ruben.launcherruby.hardware.canbus.policy.classifyIcarSample
import kotlin.math.roundToInt

internal object IcarTelemetryReducer {
    data class Result(
        val state: CarState,
        val refreshesCanHealth: Boolean
    )

    fun reduce(
        state: CarState,
        sample: CarServiceState,
        acceptSpeed: Boolean = sample.speed >= 0,
        acceptRpm: Boolean = sample.rpm >= 0
    ): Result? {
        val hasDriveData = sample.rpm != CarTelemetryManager.UNKNOWN_INT ||
            sample.speed != CarTelemetryManager.UNKNOWN_INT
        val outsideTemp = decodeOutsideTempC(sample.outsideTempRaw)
        val hasCanBodyData = sample.doorMask != CarTelemetryManager.UNKNOWN_INT ||
            sample.lightMask != CarTelemetryManager.UNKNOWN_INT ||
            sample.headLightOn != null ||
            outsideTemp != null
        val classification = classifyIcarSample(
            hasDriveData = hasDriveData,
            hasCanBodyData = hasCanBodyData,
            hasBatteryData = sample.batteryVoltage.isFinite()
        )
        if (!classification.hasAnyTelemetry) return null

        return Result(
            state = state.copy(
                canRpm = sample.rpm.takeIf { acceptRpm } ?: state.canRpm,
                canSpeed = sample.speed.takeIf { acceptSpeed } ?: state.canSpeed,
                temperaturaExterior = outsideTemp ?: state.temperaturaExterior,
                nativeAmbientAtMs = if (outsideTemp != null) 0L else state.nativeAmbientAtMs,
                puertaAbierta = sample.doorMask
                    .takeIf { it != CarTelemetryManager.UNKNOWN_INT && it != 0 }
                    ?.let { 1 }
                    ?: sample.doorMask.takeIf { it == 0 }
                    ?: state.puertaAbierta,
                doorMask = sample.doorMask
                    .takeIf { it != CarTelemetryManager.UNKNOWN_INT }
                    ?: state.doorMask,
                lightMask = sample.lightMask
                    .takeIf { it != CarTelemetryManager.UNKNOWN_INT }
                    ?: state.lightMask,
                lucesEncendidas = sample.headLightOn.toTelemetryInt(state.lucesEncendidas),
                lucesLargasActivas = state.lucesLargasActivas,
                batteryVoltage = sample.batteryVoltage
                    .takeIf { it.isFinite() }
                    ?: state.batteryVoltage,
                canTimedOut = state.canTimedOut && !classification.refreshesCanHealth,
                everReceivedCan = state.everReceivedCan || classification.refreshesCanHealth
            ),
            refreshesCanHealth = classification.refreshesCanHealth
        )
    }

    private fun decodeOutsideTempC(rawValue: Int): Int? {
        if (
            rawValue == CarTelemetryManager.UNKNOWN_INT ||
            rawValue == JANCAR_OUTSIDE_TEMP_UNKNOWN
        ) return null

        val high = (rawValue and JANCAR_TEMP_HIGH_MASK) shr JANCAR_TEMP_HIGH_SHIFT
        val low = rawValue and JANCAR_TEMP_LOW_MASK
        val hasHalfDegree = (low and JANCAR_TEMP_HALF_FLAG) != 0
        val celsius = if ((low and JANCAR_TEMP_UNIT_F_FLAG) == 0) {
            val base = high - JANCAR_TEMP_SIGN_BASE_C.toFloat()
            val offset = if (hasHalfDegree) {
                if (base < 0f) -JANCAR_TEMP_HALF_OFFSET else JANCAR_TEMP_HALF_OFFSET
            } else 0f
            base + offset
        } else {
            val baseF = high - JANCAR_TEMP_SIGN_BASE_F.toFloat()
            val offsetF = if (hasHalfDegree) {
                if (baseF < 0f) -JANCAR_TEMP_HALF_OFFSET else JANCAR_TEMP_HALF_OFFSET
            } else 0f
            (baseF + offsetF - FAHRENHEIT_FREEZING_POINT) * CELSIUS_NUMERATOR / CELSIUS_DENOMINATOR
        }
        return celsius.roundToInt()
            .takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C }
    }

    private fun Boolean?.toTelemetryInt(fallback: Int): Int = when (this) {
        true -> 1
        false -> 0
        null -> fallback
    }

    private const val EXTERIOR_TEMP_MIN_C = -45
    private const val EXTERIOR_TEMP_MAX_C = 65
    private const val JANCAR_OUTSIDE_TEMP_UNKNOWN = 255
    private const val JANCAR_TEMP_HIGH_MASK = 0xFF00
    private const val JANCAR_TEMP_HIGH_SHIFT = 8
    private const val JANCAR_TEMP_LOW_MASK = 0xFF
    private const val JANCAR_TEMP_HALF_FLAG = 0x40
    private const val JANCAR_TEMP_UNIT_F_FLAG = 1
    private const val JANCAR_TEMP_SIGN_BASE_C = 100
    private const val JANCAR_TEMP_SIGN_BASE_F = 60
    private const val JANCAR_TEMP_HALF_OFFSET = 0.5f
    private const val FAHRENHEIT_FREEZING_POINT = 32f
    private const val CELSIUS_NUMERATOR = 5f
    private const val CELSIUS_DENOMINATOR = 9f
}
