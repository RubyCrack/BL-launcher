package com.ruben.launcherruby.ui.home.telemetry

import android.content.Context
import android.os.SystemClock
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.InAppAlertPriority
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalWatchdogDiagnostics
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import java.io.File

internal class HomeHmiSafetyController(
    private val context: Context,
    private val updateThermalPerformance: (ThermalLevel, Int?, Boolean) -> Unit,
    private val sample: suspend (Long) -> ThermalZonePolicy.Reading? = { revision -> thermalReader.read(revision) },
    private val powerState: () -> McuState = { JancarMcuEventMonitor.state.value }
) {
    private var thermalLevel = LauncherEventBus.health.value.thermalLevel
    private val thermalPolicy = ThermalThrottlePolicy()
    private var lastSamplePowerRevision: Long? = null
    private var watchdogEnabled = true
    private var generation = 0L

    fun setWatchdogEnabled(enabled: Boolean) {
        if (watchdogEnabled == enabled) return
        watchdogEnabled = enabled
        generation++
        if (enabled) return

        thermalPolicy.reset()
        thermalLevel = ThermalLevel.NORMAL
        ThermalWatchdogDiagnostics.clear()
        LauncherEventBus.updateThermal(thermalLevel, null)
        updateThermalPerformance(thermalLevel, null, false)
    }

    suspend fun checkThermalHealth(showTemperature: Boolean = false) {
        if (!watchdogEnabled && !showTemperature) return
        val readPower = powerState()
        if (!readPower.powerAwake) return
        val readGeneration = generation
        val reading = sample(readPower.powerRevision)
        val currentPower = powerState()
        if (generation != readGeneration || !currentPower.powerAwake ||
            currentPower.powerRevision != readPower.powerRevision
        ) return
        if (lastSamplePowerRevision != currentPower.powerRevision) {
            thermalPolicy.reset()
            lastSamplePowerRevision = currentPower.powerRevision
        }
        val tempC = reading?.temperatureC
        ThermalWatchdogDiagnostics.record(
            tempC,
            reading?.let { "${it.name ?: "unknown"}:${it.type ?: "unknown"}" },
            SystemClock.elapsedRealtime()
        )
        val previousLevel = thermalLevel
        if (watchdogEnabled) thermalLevel = thermalPolicy.evaluate(tempC, thermalLevel)
        LauncherEventBus.updateThermal(thermalLevel, tempC)
        updateThermalPerformance(thermalLevel, tempC, ThermalZonePolicy.isCpuOrSoc(reading?.type))
        notifyTransition(previousLevel, thermalLevel)
    }

    private fun notifyTransition(previous: ThermalLevel, current: ThermalLevel) {
        when {
            previous != ThermalLevel.HOT && current == ThermalLevel.HOT ->
                AlertUtils.show(context, "Ahorro termico activo", priority = InAppAlertPriority.WARNING)
            previous == ThermalLevel.HOT && current == ThermalLevel.NORMAL ->
                AlertUtils.show(context, "Temperatura OK", priority = InAppAlertPriority.SUCCESS)
        }
    }

    private companion object {
        val thermalReader = ThermalSensorReader(::getCpuTemperature)

        private fun getCpuTemperature(): ThermalZonePolicy.Reading? {
            val dir = File("/sys/class/thermal/")
            if (!dir.exists()) return null

            try {
                val zones = dir.listFiles { file -> file.name.startsWith("thermal_zone") } ?: return null
                return ThermalZonePolicy.selectReading(zones.map(::readThermalZone))
            } catch (_: Exception) {
                return null
            }
        }

        private fun readThermalZone(zone: File): ThermalZonePolicy.Zone = ThermalZonePolicy.Zone(
            type = readZoneFile(zone, "type"),
            rawTemperature = readZoneFile(zone, "temp"),
            name = zone.name
        )

        private fun readZoneFile(zone: File, name: String): String? =
            runCatching { File(zone, name).readText() }.getOrNull()

    }
}
