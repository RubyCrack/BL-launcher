package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState

internal object CarTelemetryStateReducer {
    fun isFreshSample(sampledAtMs: Long, nowMs: Long, timeoutMs: Long): Boolean =
        sampledAtMs in 1..nowMs && nowMs - sampledAtMs < timeoutMs
    fun resolveSpeedSnapshot(
        state: CarState,
        source: String,
        lastCanSpeedEventMs: Long,
        lastObdSpeedEventMs: Long,
        nowMs: Long = maxOf(lastCanSpeedEventMs, lastObdSpeedEventMs),
        maxAgeMs: Long = SPEED_MAX_AGE_MS
    ): CarTelemetryManager.VehicleSpeedSnapshot? = resolveFreshSpeed(
        state, source, lastCanSpeedEventMs, lastObdSpeedEventMs, nowMs, maxAgeMs
    )

    private fun resolveFreshSpeed(
        state: CarState,
        source: String,
        lastCanSpeedEventMs: Long,
        lastObdSpeedEventMs: Long,
        nowMs: Long,
        maxAgeMs: Long
    ): CarTelemetryManager.VehicleSpeedSnapshot? {
        val canEnabled = source != CarTelemetryManager.SOURCE_TORQUE
        val torqueEnabled = source == CarTelemetryManager.SOURCE_AUTO ||
            source == CarTelemetryManager.SOURCE_TORQUE
        fun fresh(sampledAtMs: Long) = sampledAtMs in 1..nowMs && nowMs - sampledAtMs <= maxAgeMs
        return when {
            torqueEnabled &&
                !state.obdTimedOut &&
                state.obdSpeed >= 0 && fresh(lastObdSpeedEventMs) ->
                CarTelemetryManager.VehicleSpeedSnapshot(state.obdSpeed, lastObdSpeedEventMs)
            canEnabled &&
                !state.canTimedOut &&
                state.canSpeed >= 0 && fresh(lastCanSpeedEventMs) ->
                CarTelemetryManager.VehicleSpeedSnapshot(state.canSpeed, lastCanSpeedEventMs)
            else -> null
        }
    }

    /** Para el viaje: OBD tiene prioridad solo mientras su muestra de velocidad sea reciente. */
    fun resolveTripSpeedSnapshot(
        state: CarState,
        source: String,
        lastCanSpeedEventMs: Long,
        lastObdSpeedEventMs: Long,
        nowMs: Long
    ): CarTelemetryManager.VehicleSpeedSnapshot? {
        return resolveFreshSpeed(
            state, source, lastCanSpeedEventMs, lastObdSpeedEventMs, nowMs, TRIP_SPEED_MAX_AGE_MS
        )
    }

    fun resolvePriorities(state: CarState, source: String): CarState {
        val canEnabled = source != CarTelemetryManager.SOURCE_TORQUE
        val torqueEnabled = source == CarTelemetryManager.SOURCE_AUTO ||
            source == CarTelemetryManager.SOURCE_TORQUE
        val resolvedRpm =
            state.obdRpm.takeIf {
                torqueEnabled && !state.obdTimedOut && it >= 0
            }
                ?: state.canRpm.takeIf {
                canEnabled && !state.canTimedOut && it >= 0
                }
                ?: 0
        val resolvedSpeed =
            state.obdSpeed.takeIf {
                torqueEnabled && !state.obdTimedOut && it >= 0
            }
                ?: state.canSpeed.takeIf {
                canEnabled && !state.canTimedOut && it >= 0
                }
                ?: 0
        return state.copy(
            rpm = resolvedRpm,
            velocidad = resolvedSpeed,
            timeout = when (source) {
                CarTelemetryManager.SOURCE_TORQUE -> state.obdTimedOut
                else -> state.canTimedOut &&
                    (source != CarTelemetryManager.SOURCE_AUTO || state.obdTimedOut)
            }
        )
    }

    data class TelemetryClocks(
        val canEventMs: Long,
        val canSpeedEventMs: Long,
        val canRpmEventMs: Long,
        val obdEventMs: Long,
        val obdSpeedEventMs: Long = obdEventMs,
        val obdRpmEventMs: Long = obdEventMs,
        val obdSignalTimes: Map<String, Long> = emptyMap()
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
        puertaAbierta = CarTelemetryManager.UNKNOWN_INT,
        doorMask = CarTelemetryManager.UNKNOWN_INT,
        lightMask = CarTelemetryManager.UNKNOWN_INT,
        rangeKm = CarTelemetryManager.UNKNOWN_INT,
        tempHvacConductor = CarTelemetryManager.UNKNOWN_FLOAT,
        canRpm = CarTelemetryManager.UNKNOWN_INT,
        canSpeed = CarTelemetryManager.UNKNOWN_INT,
        canTimedOut = true
    )

    fun clearObdTelemetry(state: CarState): CarState = state.copy(
        turboBoost = CarTelemetryManager.UNKNOWN_FLOAT,
        engineLoad = CarTelemetryManager.UNKNOWN_FLOAT,
        throttlePosition = CarTelemetryManager.UNKNOWN_FLOAT,
        mapPressure = CarTelemetryManager.UNKNOWN_FLOAT,
        intakeTemp = CarTelemetryManager.UNKNOWN_INT,
        oilTemp = CarTelemetryManager.UNKNOWN_INT,
        instantConsumption = CarTelemetryManager.UNKNOWN_FLOAT,
        avgConsumption = CarTelemetryManager.UNKNOWN_FLOAT,
        obdRpm = CarTelemetryManager.UNKNOWN_INT,
        obdSpeed = CarTelemetryManager.UNKNOWN_INT,
        obdTimedOut = true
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
        val torqueEnabled = source == CarTelemetryManager.SOURCE_AUTO || source == CarTelemetryManager.SOURCE_TORQUE
        val canEnabled = source == CarTelemetryManager.SOURCE_AUTO || source == CarTelemetryManager.SOURCE_AUTOAI
        val icarEnabled = source == CarTelemetryManager.SOURCE_AUTO || source == CarTelemetryManager.SOURCE_ICAR
        fun fresh(at: Long) = at in 1..nowMs && nowMs - at < timeoutMs
        fun coolantFallback(): Int = fallbacks.canCoolant.takeIf {
            canEnabled && fresh(fallbacks.canCoolantAtMs) && it != CarTelemetryManager.UNKNOWN_INT
        }
            ?: CarTelemetryManager.UNKNOWN_INT
        fun voltageFallback(): Float = fallbacks.icarBattery.takeIf { icarEnabled && fresh(fallbacks.icarBatteryAtMs) && it.isFinite() }
            ?: CarTelemetryManager.UNKNOWN_FLOAT
        if (current.nativeAmbientAtMs > 0L && !fresh(current.nativeAmbientAtMs)) {
            current = current.copy(temperaturaExterior = CarTelemetryManager.UNKNOWN_INT, nativeAmbientAtMs = 0L)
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
        if (
            !state.obdTimedOut &&
            state.obdSpeed != CarTelemetryManager.UNKNOWN_INT &&
            nowMs - clocks.obdSpeedEventMs >= timeoutMs
        ) {
            current = current.copy(obdSpeed = CarTelemetryManager.UNKNOWN_INT)
        }
        if (!state.obdTimedOut && nowMs - clocks.obdRpmEventMs >= timeoutMs) {
            current = current.copy(obdRpm = CarTelemetryManager.UNKNOWN_INT)
        }
        if (clocks.obdSignalTimes.isNotEmpty()) {
            fun expired(signal: String): Boolean =
                nowMs - (clocks.obdSignalTimes[signal] ?: 0L) >= timeoutMs
            current = current.copy(
                turboBoost = if (expired("BOOST")) CarTelemetryManager.UNKNOWN_FLOAT else current.turboBoost,
                engineLoad = if (expired("LOAD")) CarTelemetryManager.UNKNOWN_FLOAT else current.engineLoad,
                throttlePosition = if (expired("THROTTLE")) CarTelemetryManager.UNKNOWN_FLOAT else current.throttlePosition,
                mapPressure = if (expired("MAP")) CarTelemetryManager.UNKNOWN_FLOAT else current.mapPressure,
                intakeTemp = if (expired("INTAKE")) CarTelemetryManager.UNKNOWN_INT else current.intakeTemp,
                oilTemp = if (expired("OIL")) CarTelemetryManager.UNKNOWN_INT else current.oilTemp,
                instantConsumption = if (expired("INST_CONS")) CarTelemetryManager.UNKNOWN_FLOAT else current.instantConsumption,
                avgConsumption = if (expired("AVG_CONS")) CarTelemetryManager.UNKNOWN_FLOAT else current.avgConsumption
            )
        }
        if (!state.obdTimedOut && nowMs - clocks.obdEventMs >= timeoutMs) {
            current = clearObdTelemetry(current)
        }
        val freshObdCoolant = torqueEnabled && fresh(clocks.obdSignalTimes["COOLANT"] ?: 0L)
        val freshObdVoltage = torqueEnabled && fresh(clocks.obdSignalTimes["VOLTAGE"] ?: 0L)
        current = current.copy(
            coolantTemp = if (freshObdCoolant) current.coolantTemp else coolantFallback(),
            batteryVoltage = if (freshObdVoltage) current.batteryVoltage else voltageFallback()
        )
        return resolvePriorities(current, source)
    }

    private const val TRIP_SPEED_MAX_AGE_MS = 5_000L
    internal const val SPEED_MAX_AGE_MS = 1_500L
}
