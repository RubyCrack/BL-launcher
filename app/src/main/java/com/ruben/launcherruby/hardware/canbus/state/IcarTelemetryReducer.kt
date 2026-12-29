package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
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
        acceptRpm: Boolean = sample.rpm >= 0,
        acceptBody: Boolean = true,
        bodySinceMs: Long = 0L
    ): Result? {
        val hasDriveData = (acceptRpm && sample.rpm != CarTelemetryManager.UNKNOWN_INT) ||
            (acceptSpeed && sample.speed != CarTelemetryManager.UNKNOWN_INT)
        val door = sample.doorMask.takeIf { acceptBody && sample.lastDoorAtMs >= bodySinceMs && it != CarTelemetryManager.UNKNOWN_INT }
        val light = sample.lightMask.takeIf { acceptBody && sample.lastLightAtMs >= bodySinceMs && it != CarTelemetryManager.UNKNOWN_INT }
        val headlights = sample.headLightOn.takeIf { acceptBody && sample.lastHeadLightAtMs >= bodySinceMs }
        val outsideTemp = if (acceptBody && sample.lastOutsideTempAtMs >= bodySinceMs) decodeOutsideTempC(sample.outsideTempRaw) else null
        val hasCanBodyData = door != null || light != null || headlights != null || outsideTemp != null
        val refreshesCanHealth = hasDriveData || hasCanBodyData
        if (!refreshesCanHealth && !sample.batteryVoltage.isFinite()) return null

        return Result(
            state = state.copy(
                canRpm = sample.rpm.takeIf { acceptRpm } ?: state.canRpm,
                canSpeed = sample.speed.takeIf { acceptSpeed } ?: state.canSpeed,
                temperaturaExterior = outsideTemp ?: state.temperaturaExterior,
                nativeAmbientAtMs = if (outsideTemp != null) 0L else state.nativeAmbientAtMs,
                puertaAbierta = door?.let { if (it == 0) 0 else 1 } ?: state.puertaAbierta,
                doorMask = door ?: state.doorMask,
                icarDoorAtMs = if (door != null) sample.lastDoorAtMs else state.icarDoorAtMs,
                icarHeadlightAtMs = if (headlights != null) sample.lastHeadLightAtMs else state.icarHeadlightAtMs,
                icarAmbientAtMs = if (outsideTemp != null) sample.lastOutsideTempAtMs else state.icarAmbientAtMs,
                lightMask = light ?: state.lightMask,
                lucesEncendidas = headlights.toTelemetryInt(state.lucesEncendidas),
                lucesLargasActivas = state.lucesLargasActivas,
                batteryVoltage = sample.batteryVoltage
                    .takeIf { it.isFinite() }
                    ?: state.batteryVoltage,
                canTimedOut = state.canTimedOut && !refreshesCanHealth,
                everReceivedCan = state.everReceivedCan || refreshesCanHealth
            ),
            refreshesCanHealth = refreshesCanHealth
        )
    }

    fun decodeOutsideTempC(rawValue: Int): Int? {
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
