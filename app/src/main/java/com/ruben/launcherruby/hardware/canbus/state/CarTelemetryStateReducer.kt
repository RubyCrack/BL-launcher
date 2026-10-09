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
        lastObdSpeedEventMs: Long
    ): CarTelemetryManager.VehicleSpeedSnapshot? {
        val canEnabled = source != CarTelemetryManager.SOURCE_TORQUE
        val torqueEnabled = source == CarTelemetryManager.SOURCE_AUTO ||
            source == CarTelemetryManager.SOURCE_TORQUE
        val snapshot = when {
            torqueEnabled &&
                !state.obdTimedOut &&
                state.obdSpeed != CarTelemetryManager.UNKNOWN_INT ->
                CarTelemetryManager.VehicleSpeedSnapshot(state.obdSpeed, lastObdSpeedEventMs)
            canEnabled &&
                !state.canTimedOut &&
                state.canSpeed != CarTelemetryManager.UNKNOWN_INT ->
                CarTelemetryManager.VehicleSpeedSnapshot(state.canSpeed, lastCanSpeedEventMs)
            else -> null
        }
        return snapshot?.takeIf { it.speedKmh >= 0 && it.sampledAtMs > 0L }
    }

    /** Para el viaje: OBD tiene prioridad solo mientras su muestra de velocidad sea reciente. */
    fun resolveTripSpeedSnapshot(
        state: CarState,
        source: String,
        lastCanSpeedEventMs: Long,
        lastObdSpeedEventMs: Long,
        nowMs: Long
    ): CarTelemetryManager.VehicleSpeedSnapshot? {
        fun isFresh(sampledAtMs: Long): Boolean =
            sampledAtMs in 1..nowMs && nowMs - sampledAtMs <= TRIP_SPEED_MAX_AGE_MS

        if (
            (source == CarTelemetryManager.SOURCE_AUTO || source == CarTelemetryManager.SOURCE_TORQUE) &&
            !state.obdTimedOut && state.obdSpeed >= 0 && isFresh(lastObdSpeedEventMs)
        ) return CarTelemetryManager.VehicleSpeedSnapshot(state.obdSpeed, lastObdSpeedEventMs)

        if (
            source != CarTelemetryManager.SOURCE_TORQUE &&
            !state.canTimedOut && state.canSpeed >= 0 && isFresh(lastCanSpeedEventMs)
        ) return CarTelemetryManager.VehicleSpeedSnapshot(state.canSpeed, lastCanSpeedEventMs)

        return null
    }

    fun resolvePriorities(state: CarState, source: String): CarState {
        val canEnabled = source != CarTelemetryManager.SOURCE_TORQUE
        val torqueEnabled = source == CarTelemetryManager.SOURCE_AUTO ||
            source == CarTelemetryManager.SOURCE_TORQUE
        val resolvedRpm =
            state.obdRpm.takeIf {
                torqueEnabled && !state.obdTimedOut && it != CarTelemetryManager.UNKNOWN_INT
            }
                ?: state.canRpm.takeIf {
                    canEnabled && !state.canTimedOut && it != CarTelemetryManager.UNKNOWN_INT
                }
                ?: 0
        val resolvedSpeed =
            state.obdSpeed.takeIf {
                torqueEnabled && !state.obdTimedOut && it != CarTelemetryManager.UNKNOWN_INT
            }
                ?: state.canSpeed.takeIf {
                    canEnabled && !state.canTimedOut && it != CarTelemetryManager.UNKNOWN_INT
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

    @Suppress("LongParameterList")
    fun applyTimeouts(
        state: CarState,
        source: String,
        nowMs: Long,
        lastCanEventMs: Long,
        lastCanDriveEventMs: Long,
        lastObdEventMs: Long,
        timeoutMs: Long,
        lastCanSpeedEventMs: Long,
        lastObdSpeedEventMs: Long = lastObdEventMs
    ): CarState {
        var current = state
        if (!state.canTimedOut && nowMs - lastCanEventMs >= timeoutMs) {
            current = current.copy(
                lucesEncendidas = CarTelemetryManager.UNKNOWN_INT,
                lucesLargasActivas = CarTelemetryManager.UNKNOWN_INT,
                frenoActivo = CarTelemetryManager.UNKNOWN_INT,
                temperaturaExterior = CarTelemetryManager.UNKNOWN_INT,
                puertaAbierta = CarTelemetryManager.UNKNOWN_INT,
                doorMask = CarTelemetryManager.UNKNOWN_INT,
                lightMask = CarTelemetryManager.UNKNOWN_INT,
                rangeKm = CarTelemetryManager.UNKNOWN_INT,
                tempHvacConductor = CarTelemetryManager.UNKNOWN_FLOAT,
                canRpm = CarTelemetryManager.UNKNOWN_INT,
                canSpeed = CarTelemetryManager.UNKNOWN_INT,
                canTimedOut = true
            )
        }
        if (
            !state.canTimedOut &&
            nowMs - lastCanDriveEventMs >= timeoutMs &&
            (state.canRpm != CarTelemetryManager.UNKNOWN_INT ||
                state.canSpeed != CarTelemetryManager.UNKNOWN_INT)
        ) {
            current = current.copy(
                canRpm = CarTelemetryManager.UNKNOWN_INT,
                canSpeed = CarTelemetryManager.UNKNOWN_INT
            )
        }
        if (!state.canTimedOut && nowMs - lastCanSpeedEventMs >= timeoutMs) {
            current = current.copy(canSpeed = CarTelemetryManager.UNKNOWN_INT)
        }
        if (
            !state.obdTimedOut &&
            state.obdSpeed != CarTelemetryManager.UNKNOWN_INT &&
            nowMs - lastObdSpeedEventMs >= timeoutMs
        ) {
            current = current.copy(obdSpeed = CarTelemetryManager.UNKNOWN_INT)
        }
        if (!state.obdTimedOut && nowMs - lastObdEventMs >= timeoutMs) {
            current = current.copy(
                turboBoost = CarTelemetryManager.UNKNOWN_FLOAT,
                engineLoad = CarTelemetryManager.UNKNOWN_FLOAT,
                throttlePosition = CarTelemetryManager.UNKNOWN_FLOAT,
                mapPressure = CarTelemetryManager.UNKNOWN_FLOAT,
                coolantTemp = CarTelemetryManager.UNKNOWN_INT,
                batteryVoltage = CarTelemetryManager.UNKNOWN_FLOAT,
                intakeTemp = CarTelemetryManager.UNKNOWN_INT,
                oilTemp = CarTelemetryManager.UNKNOWN_INT,
                instantConsumption = CarTelemetryManager.UNKNOWN_FLOAT,
                avgConsumption = CarTelemetryManager.UNKNOWN_FLOAT,
                obdRpm = CarTelemetryManager.UNKNOWN_INT,
                obdSpeed = CarTelemetryManager.UNKNOWN_INT,
                obdTimedOut = true
            )
        }
        return resolvePriorities(current, source)
    }

    private const val TRIP_SPEED_MAX_AGE_MS = 5_000L
}
