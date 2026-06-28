package com.ruben.launcherruby.ui.home

import android.content.Context
import android.content.SharedPreferences
import android.view.View
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import com.ruben.launcherruby.ui.views.RadioWaveView
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HomeHmiSafetyController(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val restoreMusicControls: () -> Unit,
    private val updateThermalPerformance: (Boolean, Int?) -> Unit
) {
    private var controlsLayout: View? = null
    private var previousButton: View? = null
    private var nextButton: View? = null
    private var songTitle: TextView? = null
    private var animatedBackground: AnimatedGradientView? = null
    private var radioWaveView: RadioWaveView? = null
    private var reducedBySpeed = false
    private var thermalThrottleActive = false
    private val thermalPolicy = ThermalThrottlePolicy()

    fun bindViews(
        controlsLayout: View?,
        previousButton: View?,
        nextButton: View?,
        songTitle: TextView?,
        animatedBackground: AnimatedGradientView?,
        radioWaveView: RadioWaveView?
    ) {
        this.controlsLayout = controlsLayout
        this.previousButton = previousButton
        this.nextButton = nextButton
        this.songTitle = songTitle
        this.animatedBackground = animatedBackground
        this.radioWaveView = radioWaveView
    }

    fun manageBySpeed(speed: Int, cachedSpeedAdaptiveHmi: Boolean?) {
        val preferred = cachedSpeedAdaptiveHmi
            ?: prefs.getBoolean(Prefs.Key.SPEED_ADAPTIVE_HMI, Prefs.Default.SPEED_ADAPTIVE_HMI)
        if (!preferred) {
            if (reducedBySpeed) restoreNormalHmi()
            return
        }
        val highSpeedMode = speed > HIGH_SPEED_HMI_THRESHOLD_KMH
        if (highSpeedMode && !reducedBySpeed) applySafetyHmi()
        else if (!highSpeedMode && reducedBySpeed) restoreNormalHmi()
    }

    fun areMusicControlsSuppressed(): Boolean = reducedBySpeed

    fun checkThermalHealth() {
        lifecycleScope.launch {
            val tempC = withContext(thermalDispatcher) {
                kotlinx.coroutines.withTimeoutOrNull(2000L) {
                    getCpuTemperature()
                }
            }
            
            // Si no podemos leer la temperatura, asumimos que no hay sobrecalentamiento
            // pero actualizamos la UI para mostrar "TEMP N/A" o similar (tempC = null)
            val currentTemp = tempC
            
            when (thermalPolicy.evaluate(currentTemp, thermalThrottleActive)) {
                ThermalThrottlePolicy.Decision.ENABLE -> enableThermalSaving(currentTemp)
                ThermalThrottlePolicy.Decision.DISABLE -> disableThermalSaving(currentTemp)
                ThermalThrottlePolicy.Decision.KEEP -> {
                    LauncherEventBus.updateThermal(thermalThrottleActive, currentTemp)
                    updateThermalPerformance(thermalThrottleActive, currentTemp)
                }
            }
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
                if (reading.isCpuOrSoc) {
                    return reading.value
                }
                if (maxTemp == null || reading.value > maxTemp) {
                    maxTemp = reading.value
                }
            }
        } catch (e: Exception) {
            // Ignore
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
        
        val temp = if (rawTemp > 1000) rawTemp / 1000 else rawTemp
        
        // Ignorar lecturas locas (ej. -30 o 300 grados)
        if (temp !in 0..150) return null
        
        val isCpuOrSoc = type.contains("cpu") || type.contains("soc") || type.contains("mtktsc")
        return ThermalReading(temp, isCpuOrSoc)
    }

    private fun applySafetyHmi() {
        reducedBySpeed = true
        controlsLayout?.animate()?.cancel()
        controlsLayout?.animate()?.alpha(0f)?.setDuration(HMI_ANIMATION_MS)?.withLayer()?.withEndAction {
            if (reducedBySpeed) controlsLayout?.visibility = View.GONE
        }?.start()
        previousButton?.visibility = View.GONE
        nextButton?.visibility = View.GONE
        songTitle?.animate()?.cancel()
        songTitle?.animate()?.scaleX(HMI_TITLE_SCALE)?.scaleY(HMI_TITLE_SCALE)?.setDuration(HMI_ANIMATION_MS)?.withLayer()?.start()
    }

    private fun restoreNormalHmi() {
        reducedBySpeed = false
        restoreMusicControls()
        controlsLayout?.animate()?.cancel()
        controlsLayout?.animate()?.alpha(1f)?.setDuration(HMI_ANIMATION_MS)?.withLayer()?.start()
        songTitle?.animate()?.cancel()
        songTitle?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(HMI_ANIMATION_MS)?.withLayer()?.start()
        // FIX-A2: Reanudar animaciones decorativas que gestionarHmiPorVelocidad()
        // detuvo (radioWaveView, animatedBackground, albumGlow). Sin esto, el
        // visualizador de radio se queda oculto tras bajar de 80 km/h.
        animatedBackground?.reanudarAnimador()
    }

    private fun enableThermalSaving(tempC: Int? = null) {
        thermalThrottleActive = true
        LauncherEventBus.updateThermal(true, tempC)
        updateThermalPerformance(true, tempC)
        animatedBackground?.pausarAnimador()
        radioWaveView?.detener()
        AlertUtils.show(context, "Ahorro térmico activo 🌡️")
    }

    private fun disableThermalSaving(tempC: Int? = null) {
        thermalThrottleActive = false
        LauncherEventBus.updateThermal(false, tempC)
        // updateThermalPerformance (actualizarEstadoTermicoPerformance) re-evalúa el fondo musical
        // y lo reanuda SOLO si hay música. Antes se reanudaba aquí incondicionalmente, animando el
        // gradiente sin música tras salir del ahorro térmico.
        updateThermalPerformance(false, tempC)
        AlertUtils.show(context, "Temperatura OK")
    }

    private companion object {
        private const val HIGH_SPEED_HMI_THRESHOLD_KMH = 80
        private const val HMI_ANIMATION_MS = 500L
        private const val HMI_TITLE_SCALE = 1.15f
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        // Aumentado a 2 para evitar que un solo file-lock bloquee el watchdog completo
        private val thermalDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(2)
    }
}
