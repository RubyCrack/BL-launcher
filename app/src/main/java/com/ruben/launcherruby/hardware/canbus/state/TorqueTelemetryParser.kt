package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState

internal object TorqueTelemetryParser {
    private const val PID_RPM = "ff100c"
    private const val PID_SPEED = "ff100d"
    private const val PID_COOLANT = "ff1005"
    private const val PID_LOAD = "ff1004"
    private const val PID_BOOST = "ff1102"
    private const val PID_VOLTAGE = "ff1042"
    private const val PID_INTAKE = "ff100f"
    private const val PID_OIL = "ff105c"
    private const val PID_THROTTLE = "ff1011"
    private const val PID_MAP = "ff100b"
    private const val PID_INST_CONSUMPTION = "ff125a"
    private const val PID_AVG_CONSUMPTION = "ff125c"

    fun apply(state: CarState, keys: Array<String>, values: FloatArray): CarState {
        var obdRpm = state.obdRpm
        var obdSpeed = state.obdSpeed
        var coolantTemp = state.coolantTemp
        var engineLoad = state.engineLoad
        var turboBoost = state.turboBoost
        var batteryVoltage = state.batteryVoltage
        var intakeTemp = state.intakeTemp
        var oilTemp = state.oilTemp
        var instantConsumption = state.instantConsumption
        var avgConsumption = state.avgConsumption
        var throttlePosition = state.throttlePosition
        var mapPressure = state.mapPressure
        var lastPidName = state.lastObdPidName

        repeat(minOf(keys.size, values.size)) { index ->
            val value = values[index]
            if (keys[index].equals(PID_INST_CONSUMPTION, ignoreCase = true)) {
                instantConsumption = value.takeIf { it.isFinite() && it >= 0f } ?: Float.NaN
                lastPidName = "INST_CONS"
                return@repeat
            }
            if (!value.isFinite()) return@repeat
            when (keys[index].lowercase()) {
                PID_RPM -> if (value >= 0f) { obdRpm = value.toInt(); lastPidName = "RPM" }
                PID_SPEED -> if (value >= 0f) { obdSpeed = value.toInt(); lastPidName = "SPEED" }
                PID_COOLANT -> { coolantTemp = value.toInt(); lastPidName = "COOLANT" }
                PID_LOAD -> { engineLoad = value; lastPidName = "LOAD" }
                PID_BOOST -> { turboBoost = value; lastPidName = "BOOST" }
                PID_VOLTAGE -> { batteryVoltage = value; lastPidName = "VOLTAGE" }
                PID_INTAKE -> { intakeTemp = value.toInt(); lastPidName = "INTAKE" }
                PID_OIL -> { oilTemp = value.toInt(); lastPidName = "OIL" }
                PID_AVG_CONSUMPTION -> { avgConsumption = value; lastPidName = "AVG_CONS" }
                PID_THROTTLE -> { throttlePosition = value; lastPidName = "THROTTLE" }
                PID_MAP -> { mapPressure = value; lastPidName = "MAP" }
            }
        }
        return state.copy(
            torqueInstalled = true,
            obdTimedOut = false,
            everReceivedObd = true,
            obdRpm = obdRpm,
            obdSpeed = obdSpeed,
            coolantTemp = coolantTemp,
            engineLoad = engineLoad,
            turboBoost = turboBoost,
            batteryVoltage = batteryVoltage,
            intakeTemp = intakeTemp,
            oilTemp = oilTemp,
            instantConsumption = instantConsumption,
            avgConsumption = avgConsumption,
            throttlePosition = throttlePosition,
            mapPressure = mapPressure,
            lastObdPidName = lastPidName
        )
    }

    data class ConsumptionSample(val value: Float, val sampledAtMs: Long)

    /** A separate clock avoids waking every CarState observer for unchanged fuel values. */
    fun consumptionSample(keys: Array<String>, values: FloatArray, sampledAtMs: Long): ConsumptionSample? {
        for (index in minOf(keys.size, values.size) - 1 downTo 0) {
            if (keys[index].equals(PID_INST_CONSUMPTION, ignoreCase = true)) {
                return ConsumptionSample(values[index].takeIf { it.isFinite() && it >= 0f } ?: Float.NaN, sampledAtMs)
            }
        }
        return null
    }

    fun hasSpeedSample(keys: Array<String>, values: FloatArray): Boolean {
        val count = minOf(keys.size, values.size)
        return (0 until count).any { index ->
            keys[index].equals(PID_SPEED, ignoreCase = true) && values[index].isFinite() && values[index] >= 0f
        }
    }

    fun hasRpmSample(keys: Array<String>, values: FloatArray): Boolean {
        val count = minOf(keys.size, values.size)
        return (0 until count).any { index ->
            keys[index].equals(PID_RPM, ignoreCase = true) && values[index].isFinite() && values[index] >= 0f
        }
    }

    /** Signal names match CarState fields without adding sample timestamps to UI equality. */
    fun sampledSignalNames(keys: Array<String>, values: FloatArray): Set<String> = buildSet {
        repeat(minOf(keys.size, values.size)) { index ->
            val name = nameFor(keys[index]) ?: return@repeat
            val value = values[index]
            if (value.isFinite() &&
                (name != "INST_CONS" || value >= 0f) &&
                (name != "RPM" && name != "SPEED" || value >= 0f)
            ) add(name)
        }
    }

    fun nameFor(key: String): String? = when (key.lowercase()) {
        PID_RPM -> "RPM"
        PID_SPEED -> "SPEED"
        PID_COOLANT -> "COOLANT"
        PID_LOAD -> "LOAD"
        PID_BOOST -> "BOOST"
        PID_VOLTAGE -> "VOLTAGE"
        PID_INTAKE -> "INTAKE"
        PID_OIL -> "OIL"
        PID_INST_CONSUMPTION -> "INST_CONS"
        PID_AVG_CONSUMPTION -> "AVG_CONS"
        PID_THROTTLE -> "THROTTLE"
        PID_MAP -> "MAP"
        else -> null
    }
}
