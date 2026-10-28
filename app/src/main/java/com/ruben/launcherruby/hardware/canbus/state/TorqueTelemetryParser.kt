package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState

internal object TorqueTelemetryParser {
    data class Parsed(val state: CarState, val signals: Set<String>)

    // Work bounds for an external broadcast, not limits on ECU support.
    fun acceptsPacket(keys: Array<out String?>, values: FloatArray): Boolean =
        keys.size in 1..128 && keys.size == values.size && keys.all { it == null || it.length <= 32 }

    fun parse(state: CarState, keys: Array<out String?>, values: FloatArray): Parsed {
        if (!acceptsPacket(keys, values)) return Parsed(state, emptySet())
        var obdRpm = state.obdRpm
        var obdSpeed = state.obdSpeed
        var coolantTemp = state.coolantTemp
        var engineLoad = state.engineLoad
        var turboBoost = state.turboBoost
        var batteryVoltage = state.batteryVoltage
        var intakeTemp = state.intakeTemp
        var oilTemp = state.oilTemp
        var throttlePosition = state.throttlePosition
        var mapPressure = state.mapPressure
        var lastPidName = state.lastObdPidName
        val signals = mutableSetOf<String>()

        for (index in keys.indices) {
            val name = nameFor(keys[index]) ?: continue
            val value = values[index]
            if (!acceptsValue(name, value)) continue
            signals += name
            lastPidName = name
            when (name) {
                "RPM" -> obdRpm = value.toInt()
                "SPEED" -> obdSpeed = value.toInt()
                "COOLANT" -> coolantTemp = value.toInt()
                "LOAD" -> engineLoad = value
                "BOOST" -> turboBoost = value
                "VOLTAGE" -> batteryVoltage = value
                "INTAKE" -> intakeTemp = value.toInt()
                "OIL" -> oilTemp = value.toInt()
                "THROTTLE" -> throttlePosition = value
                "MAP" -> mapPressure = value
            }
        }
        if (signals.isEmpty()) return Parsed(state, emptySet())
        return Parsed(state.copy(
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
            throttlePosition = throttlePosition,
            mapPressure = mapPressure,
            lastObdPidName = lastPidName
        ), signals)
    }

    // Mode 01 encoding domains in metric units, never engine-specific gauge thresholds.
    private fun acceptsValue(name: String, value: Float): Boolean = value.isFinite() && when (name) {
        "RPM" -> value in 0f..16383.75f
        "SPEED", "MAP" -> value in 0f..255f
        "COOLANT", "INTAKE", "OIL" -> value in -40f..215f
        "LOAD", "THROTTLE" -> value in 0f..100f
        "VOLTAGE" -> value in 0f..65.535f
        "BOOST" -> true // Torque-derived; no standard-PID range established for this value.
        else -> false
    }

    // ff125a/ff125c remain capture candidates: neither their identity nor unit is confirmed.
    fun nameFor(key: String?): String? = when (key?.lowercase()) {
        "ff100c" -> "RPM"
        "ff100d" -> "SPEED"
        "ff1005" -> "COOLANT"
        "ff1004" -> "LOAD"
        "ff1102" -> "BOOST"
        "ff1042" -> "VOLTAGE"
        "ff100f" -> "INTAKE"
        "ff105c" -> "OIL"
        "ff1011" -> "THROTTLE"
        "ff100b" -> "MAP"
        else -> null
    }
}
