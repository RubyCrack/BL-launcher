package com.ruben.launcherruby.ui.home.telemetry

import android.content.Context
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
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
            val tempC = withContext(thermalDispatcher) {
                kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                    getCpuTemperature()
                }
            }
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
                AlertUtils.show(context, "Ahorro termico activo")
            previous == ThermalLevel.HOT && current == ThermalLevel.NORMAL ->
                AlertUtils.show(context, "Temperatura OK")
        }
    }

    private fun getCpuTemperature(): Int? {
        val dir = File("/sys/class/thermal/")
        if (!dir.exists()) return null

        var maxTemp: Int? = null
        try {
            val zones = dir.listFiles { file -> file.name.startsWith("thermal_zone") } ?: return null
            for (zone in zones) {
                val reading = processThermalZone(zone) ?: continue
                if (reading.isCpuOrSoc) return reading.value
                if (maxTemp == null || reading.value > maxTemp) maxTemp = reading.value
            }
        } catch (_: Exception) {
            return maxTemp
        }
        return maxTemp
    }

    private data class ThermalReading(val value: Int, val isCpuOrSoc: Boolean)

    private fun processThermalZone(zone: File): ThermalReading? {
        val tempFile = File(zone, "temp")
        val typeFile = File(zone, "type")
        if (!tempFile.exists()) return null

        val rawTemp = tempFile.readText().trim().toIntOrNull() ?: return null
        val type = if (typeFile.exists()) typeFile.readText().trim().lowercase() else ""
        val temp = if (rawTemp > 1_000) rawTemp / 1_000 else rawTemp
        if (temp !in 0..150) return null

        val isCpuOrSoc = type.contains("cpu") || type.contains("soc") || type.contains("mtktsc")
        return ThermalReading(temp, isCpuOrSoc)
    }

    private companion object {
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private val thermalDispatcher = DispatcherProvider.io.limitedParallelism(2)
    }
}
