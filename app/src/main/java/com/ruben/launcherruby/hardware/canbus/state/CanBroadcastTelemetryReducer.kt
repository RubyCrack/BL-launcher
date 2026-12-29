package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState

internal interface CanTelemetryExtras {
    fun contains(key: String): Boolean
    fun value(key: String): Any?
}

internal object CanBroadcastTelemetryReducer {
    private fun outsideTemperature(extras: CanTelemetryExtras): Int? = extras.firstFloat(OUTSIDE_TEMP_KEYS)
        ?.toInt()?.takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C }

    fun hasSpeedSample(extras: CanTelemetryExtras): Boolean =
        speedSample(extras) != null

    fun hasRpmSample(extras: CanTelemetryExtras): Boolean =
        rpmSample(extras) != null

    fun hasCarInfoSignal(extras: CanTelemetryExtras): Boolean =
        speedSample(extras) != null ||
            rpmSample(extras) != null ||
            extras.firstBoolean(HEADLIGHT_KEYS) != null ||
            extras.firstBoolean(HIGH_BEAM_KEYS) != null ||
            extras.firstBoolean(BRAKE_KEYS) != null ||
            extras.firstBoolean(DOOR_KEYS) != null ||
            outsideTemperature(extras) != null

    fun hasHvacSignal(extras: CanTelemetryExtras): Boolean =
        outsideTemperature(extras) != null ||
            extras.firstFloat(DRIVER_TEMP_KEYS)?.let { it > HVAC_TEMP_UNKNOWN_THRESHOLD } == true

    fun speedSample(extras: CanTelemetryExtras): Int? = extras.firstDriveSample(SPEED_KEYS)

    fun rpmSample(extras: CanTelemetryExtras): Int? = extras.firstDriveSample(RPM_KEYS)

    fun reduceCarInfo(
        state: CarState,
        extras: CanTelemetryExtras,
        speed: Int? = speedSample(extras),
        rpm: Int? = rpmSample(extras)
    ): CarState {
        val door = extras.firstBoolean(DOOR_KEYS)
        val headlights = extras.firstBoolean(HEADLIGHT_KEYS)
        val outside = outsideTemperature(extras)
        return state.copy(
            canSpeed = speed ?: state.canSpeed,
            canRpm = rpm ?: state.canRpm,
            lucesEncendidas = headlights.toTelemetryInt(state.lucesEncendidas),
            icarHeadlightAtMs = if (headlights != null) 0L else state.icarHeadlightAtMs,
            lucesLargasActivas = extras.firstBoolean(HIGH_BEAM_KEYS).toTelemetryInt(state.lucesLargasActivas),
            frenoActivo = extras.firstBoolean(BRAKE_KEYS).toTelemetryInt(state.frenoActivo),
            puertaAbierta = door.toTelemetryInt(state.puertaAbierta),
            doorMask = if (door != null && state.icarDoorAtMs > 0L) CarTelemetryManager.UNKNOWN_INT else state.doorMask,
            icarDoorAtMs = if (door != null) 0L else state.icarDoorAtMs,
            temperaturaExterior = outside ?: state.temperaturaExterior,
            nativeAmbientAtMs = if (outside != null) 0L else state.nativeAmbientAtMs,
            icarAmbientAtMs = if (outside != null) 0L else state.icarAmbientAtMs,
            canTimedOut = false,
            everReceivedCan = true
        )
    }

    fun reduceHvac(state: CarState, extras: CanTelemetryExtras): CarState {
        val driverTemp = extras.firstFloat(DRIVER_TEMP_KEYS)
        val outside = outsideTemperature(extras)
        return state.copy(
            temperaturaExterior = outside ?: state.temperaturaExterior,
            icarAmbientAtMs = if (outside != null) 0L else state.icarAmbientAtMs,
            tempHvacConductor = driverTemp
                ?.takeIf { it > HVAC_TEMP_UNKNOWN_THRESHOLD }
                ?: state.tempHvacConductor,
            nativeAmbientAtMs = if (outside != null) 0L else state.nativeAmbientAtMs,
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

    private fun CanTelemetryExtras.firstDriveSample(keys: Array<String>): Int? {
        for (key in keys) {
            if (!contains(key)) continue
            val parsed = when (val raw = value(key)) {
                is Number -> raw.toDouble()
                is String -> raw.trim().replace(',', '.').toDoubleOrNull()
                else -> null
            }
            return parsed?.takeIf {
                it.isFinite() && it >= 0.0 && it <= Int.MAX_VALUE.toDouble()
            }?.toInt()
        }
        return null
    }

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
        is Number -> toDouble().takeIf { it.isFinite() }?.let {
            when (it) {
                0.0 -> false
                1.0 -> true
                else -> null
            }
        }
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
