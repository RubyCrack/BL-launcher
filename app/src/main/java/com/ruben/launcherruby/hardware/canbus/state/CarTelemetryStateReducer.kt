package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState

internal object CarTelemetryStateReducer {
    fun isFreshSample(sampledAtMs: Long, nowMs: Long, timeoutMs: Long): Boolean =
        sampledAtMs in 1..nowMs && nowMs - sampledAtMs < timeoutMs
    fun resolveSpeedSnapshot(
        state: CarState,
        lastCanSpeedEventMs: Long,
        nowMs: Long,
        maxAgeMs: Long = SPEED_MAX_AGE_MS
    ): CarTelemetryManager.VehicleSpeedSnapshot? =
        state.canSpeed.takeIf {
            !state.canTimedOut && it >= 0 &&
                lastCanSpeedEventMs in 1..nowMs && nowMs - lastCanSpeedEventMs <= maxAgeMs
        }?.let { CarTelemetryManager.VehicleSpeedSnapshot(it, lastCanSpeedEventMs) }

    fun resolveTripSpeedSnapshot(
        state: CarState,
        lastCanSpeedEventMs: Long,
        nowMs: Long
    ): CarTelemetryManager.VehicleSpeedSnapshot? =
        resolveSpeedSnapshot(state, lastCanSpeedEventMs, nowMs, TRIP_SPEED_MAX_AGE_MS)

    fun resolveDriveValues(state: CarState): CarState = state.copy(
        rpm = state.canRpm.takeIf { !state.canTimedOut && it >= 0 } ?: 0
    )

    data class TelemetryClocks(
        val canEventMs: Long,
        val canSpeedEventMs: Long,
        val canRpmEventMs: Long
    )

    data class FallbackSensors(
        val canCoolant: Int = CarTelemetryManager.UNKNOWN_INT,
        val canCoolantAtMs: Long = 0L,
        val icarBattery: Float = CarTelemetryManager.UNKNOWN_FLOAT,
        val icarBatteryAtMs: Long = 0L
    )

    fun clearCanTelemetry(state: CarState): CarState = state.copy(
        lucesEncendidas = CarTelemetryManager.UNKNOWN_INT,
        lucesLargasActivas = CarTelemetryManager.UNKNOWN_INT,
        frenoActivo = CarTelemetryManager.UNKNOWN_INT,
        temperaturaExterior = CarTelemetryManager.UNKNOWN_INT,
        nativeAmbientAtMs = 0L,
        icarDoorAtMs = 0L,
        icarHeadlightAtMs = 0L,
        icarAmbientAtMs = 0L,
        puertaAbierta = CarTelemetryManager.UNKNOWN_INT,
        doorMask = CarTelemetryManager.UNKNOWN_INT,
        lightMask = CarTelemetryManager.UNKNOWN_INT,
        rangeKm = CarTelemetryManager.UNKNOWN_INT,
        tempHvacConductor = CarTelemetryManager.UNKNOWN_FLOAT,
        driverHvacSetpoint = null,
        canRpm = CarTelemetryManager.UNKNOWN_INT,
        canSpeed = CarTelemetryManager.UNKNOWN_INT,
        canTimedOut = true
    )

    fun applyTimeouts(
        state: CarState,
        source: String,
        nowMs: Long,
        clocks: TelemetryClocks,
        timeoutMs: Long,
        fallbacks: FallbackSensors = FallbackSensors()
    ): CarState {
        var current = state
        val canEnabled = source == CarTelemetryManager.SOURCE_AUTO || source == CarTelemetryManager.SOURCE_AUTOAI
        val icarEnabled = source == CarTelemetryManager.SOURCE_AUTO || source == CarTelemetryManager.SOURCE_ICAR
        fun fresh(at: Long) = at in 1..nowMs && nowMs - at < timeoutMs
        fun coolantFallback(): Int = fallbacks.canCoolant.takeIf {
            canEnabled && fresh(fallbacks.canCoolantAtMs) && it != CarTelemetryManager.UNKNOWN_INT
        }
            ?: CarTelemetryManager.UNKNOWN_INT
        fun voltageFallback(): Float = fallbacks.icarBattery.takeIf { icarEnabled && fresh(fallbacks.icarBatteryAtMs) && it.isFinite() }
            ?: CarTelemetryManager.UNKNOWN_FLOAT
        fun expired(at: Long) = at > 0L && !fresh(at)
        if (expired(current.nativeAmbientAtMs) || expired(current.icarAmbientAtMs)) {
            current = current.copy(
                temperaturaExterior = CarTelemetryManager.UNKNOWN_INT, nativeAmbientAtMs = 0L, icarAmbientAtMs = 0L
            )
        }
        if (expired(current.icarDoorAtMs)) {
            current = current.copy(
                puertaAbierta = CarTelemetryManager.UNKNOWN_INT, doorMask = CarTelemetryManager.UNKNOWN_INT, icarDoorAtMs = 0L
            )
        }
        if (expired(current.icarHeadlightAtMs)) {
            current = current.copy(lucesEncendidas = CarTelemetryManager.UNKNOWN_INT, icarHeadlightAtMs = 0L)
        }
        if (!state.canTimedOut && nowMs - clocks.canEventMs >= timeoutMs) {
            current = clearCanTelemetry(current)
        }
        if (!state.canTimedOut && nowMs - clocks.canRpmEventMs >= timeoutMs) {
            current = current.copy(canRpm = CarTelemetryManager.UNKNOWN_INT)
        }
        if (!state.canTimedOut && nowMs - clocks.canSpeedEventMs >= timeoutMs) {
            current = current.copy(canSpeed = CarTelemetryManager.UNKNOWN_INT)
        }
        current = current.copy(
            coolantTemp = coolantFallback(),
            batteryVoltage = voltageFallback()
        )
        return resolveDriveValues(current)
    }

    private const val TRIP_SPEED_MAX_AGE_MS = 5_000L
    internal const val SPEED_MAX_AGE_MS = 1_500L
}
