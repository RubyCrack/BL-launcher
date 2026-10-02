package com.ruben.launcherruby.ui.home.telemetry

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.InAppAlertPriority
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalWatchdogDiagnostics
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HomeHmiSafetyController(
    private val context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val updateThermalPerformance: (ThermalLevel, Int?) -> Unit
) {
    private var thermalLevel = LauncherEventBus.health.value.thermalLevel
    private val thermalPolicy = ThermalThrottlePolicy()

    fun checkThermalHealth() {
        lifecycleScope.launch {
            val reading = withContext(thermalDispatcher) {
                kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                    getCpuTemperature()
                }
            }
            val tempC = reading?.temperatureC
            ThermalWatchdogDiagnostics.latest = ThermalWatchdogDiagnostics.Reading(
                tempC, reading?.let { "${it.name ?: "unknown"}:${it.type ?: "unknown"}" },
                SystemClock.elapsedRealtime()
            )
            val previousLevel = thermalLevel
            thermalLevel = thermalPolicy.evaluate(tempC, thermalLevel)
            LauncherEventBus.updateThermal(thermalLevel, tempC)
            updateThermalPerformance(thermalLevel, tempC)
            notifyTransition(previousLevel, thermalLevel)
        }
    }

    private fun notifyTransition(previous: ThermalLevel, current: ThermalLevel) {
        when {
            previous != ThermalLevel.HOT && current == ThermalLevel.HOT ->
                AlertUtils.show(context, "Ahorro termico activo", priority = InAppAlertPriority.WARNING)
            previous == ThermalLevel.HOT && current == ThermalLevel.NORMAL ->
                AlertUtils.show(context, "Temperatura OK", priority = InAppAlertPriority.SUCCESS)
        }
    }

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

    private companion object {
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private val thermalDispatcher = DispatcherProvider.io.limitedParallelism(2)
    }
}
