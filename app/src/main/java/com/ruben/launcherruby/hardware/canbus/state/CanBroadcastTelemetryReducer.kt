package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState

internal interface CanTelemetryExtras {
    fun contains(key: String): Boolean
    fun value(key: String): Any?
}

internal object CanBroadcastTelemetryReducer {
    fun hasSpeedSample(extras: CanTelemetryExtras): Boolean =
        extras.firstInt(SPEED_KEYS)?.let { it >= 0 } == true

    fun hasRpmSample(extras: CanTelemetryExtras): Boolean =
        extras.firstInt(RPM_KEYS)?.let { it >= 0 } == true

    fun reduceCarInfo(state: CarState, extras: CanTelemetryExtras): CarState = state.copy(
        canSpeed = extras.firstInt(SPEED_KEYS) ?: state.canSpeed,
        canRpm = extras.firstInt(RPM_KEYS) ?: state.canRpm,
        lucesEncendidas = extras.firstBoolean(HEADLIGHT_KEYS).toTelemetryInt(state.lucesEncendidas),
        lucesLargasActivas = extras.firstBoolean(HIGH_BEAM_KEYS)
            .toTelemetryInt(state.lucesLargasActivas),
        frenoActivo = extras.firstBoolean(BRAKE_KEYS).toTelemetryInt(state.frenoActivo),
        puertaAbierta = extras.firstBoolean(DOOR_KEYS).toTelemetryInt(state.puertaAbierta),
        temperaturaExterior = extras.firstFloat(OUTSIDE_TEMP_KEYS)
            ?.toInt()
            ?.takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C }
            ?: state.temperaturaExterior,
        canTimedOut = false,
        everReceivedCan = true
    )

    fun reduceHvac(state: CarState, extras: CanTelemetryExtras): CarState {
        val driverTemp = extras.firstFloat(DRIVER_TEMP_KEYS)
        return state.copy(
            temperaturaExterior = extras.firstFloat(OUTSIDE_TEMP_KEYS)
                ?.toInt()
                ?.takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C }
                ?: state.temperaturaExterior,
            tempHvacConductor = driverTemp
                ?.takeIf { it > HVAC_TEMP_UNKNOWN_THRESHOLD }
                ?: state.tempHvacConductor,
            canTimedOut = false,
            everReceivedCan = true
        )
    }

    private fun CanTelemetryExtras.firstFloat(keys: Array<String>): Float? {
        for (key in keys) {
            if (contains(key)) return value(key).toFiniteFloat()
        }
        return null
    }

    private fun CanTelemetryExtras.firstInt(keys: Array<String>): Int? =
        firstFloat(keys)?.toInt()

    private fun CanTelemetryExtras.firstBoolean(keys: Array<String>): Boolean? {
        for (key in keys) {
            if (contains(key)) return value(key).toBooleanValue()
        }
        return null
    }

    private fun Any?.toFiniteFloat(): Float? {
        val parsed = when (this) {
            is Float -> this
            is Double -> toFloat()
            is Int -> toFloat()
            is Long -> toFloat()
            is Short -> toFloat()
            is Byte -> toFloat()
            is String -> trim().replace(',', '.').toFloatOrNull()
            else -> null
        }
        return parsed?.takeIf { it.isFinite() }
    }

    private fun Any?.toBooleanValue(): Boolean? = when (this) {
        is Boolean -> this
        is Number -> toInt() != 0
        is String -> when (trim().lowercase()) {
            "1", "true", "on", "yes" -> true
            "0", "false", "off", "no" -> false
            else -> null
        }
        else -> null
    }

    private fun Boolean?.toTelemetryInt(fallback: Int): Int = when (this) {
        true -> 1
        false -> 0
        null -> fallback
    }

    private val SPEED_KEYS = arrayOf("speed", "vehicle_speed", "car_speed", "speedFloat")
    private val RPM_KEYS = arrayOf("rpm", "engine_rpm", "engineRpm")
    private val HEADLIGHT_KEYS = arrayOf("light_near", "headlight")
    private val HIGH_BEAM_KEYS = arrayOf("light_far", "highBeam")
    private val BRAKE_KEYS = arrayOf("brake", "brakeLight")
    private val DOOR_KEYS = arrayOf("door", "door_all")
    private val OUTSIDE_TEMP_KEYS = arrayOf("out_temp", "exterior_temp")
    private val DRIVER_TEMP_KEYS = arrayOf("driver_temp", "hvac_temp_l")
    private const val EXTERIOR_TEMP_MIN_C = -45
    private const val EXTERIOR_TEMP_MAX_C = 65
    private const val HVAC_TEMP_UNKNOWN_THRESHOLD = -500f
}
