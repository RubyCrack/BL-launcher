package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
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
    private var songTitle: TextView? = null
    private var animatedBackground: AnimatedGradientView? = null
    private var radioWaveView: RadioWaveView? = null
    private var reducedBySpeed = false
    private var thermalThrottleActive = false

    fun bindViews(
        controlsLayout: View?,
        songTitle: TextView?,
        animatedBackground: AnimatedGradientView?,
        radioWaveView: RadioWaveView?
    ) {
        this.controlsLayout = controlsLayout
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

    fun checkThermalHealth() {
        lifecycleScope.launch {
            val tempC = withContext(thermalDispatcher) {
                runCatching {
                    val thermalFile = File(THERMAL_ZONE_0_PATH)
                    if (!thermalFile.exists()) return@runCatching null
                    // Timeout defensivo: si el kernel se bloquea, no matamos el thread pool para siempre
                    kotlinx.coroutines.withTimeoutOrNull(2000L) {
                        val rawTemp = thermalFile.readText().trim().toInt()
                        if (rawTemp > THERMAL_MILLI_CELSIUS_THRESHOLD) rawTemp / THERMAL_MILLI_CELSIUS_THRESHOLD else rawTemp
                    }
                }.getOrNull()
            } ?: return@launch

            when {
                tempC > THERMAL_ENABLE_C && !thermalThrottleActive -> enableThermalSaving(tempC)
                tempC < THERMAL_DISABLE_C && thermalThrottleActive -> disableThermalSaving(tempC)
                else -> {
                    LauncherEventBus.updateThermal(thermalThrottleActive, tempC)
                    updateThermalPerformance(thermalThrottleActive, tempC)
                }
            }
        }
    }

    private fun applySafetyHmi() {
        reducedBySpeed = true
        controlsLayout?.animate()?.cancel()
        controlsLayout?.animate()?.alpha(0f)?.setDuration(HMI_ANIMATION_MS)?.withLayer()?.withEndAction {
            if (reducedBySpeed) controlsLayout?.visibility = View.GONE
        }?.start()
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
        updateThermalPerformance(false, tempC)
        animatedBackground?.reanudarAnimador()
        AlertUtils.show(context, "Temperatura OK")
    }

    private companion object {
        private const val HIGH_SPEED_HMI_THRESHOLD_KMH = 80
        private const val HMI_ANIMATION_MS = 500L
        private const val HMI_TITLE_SCALE = 1.15f
        private const val THERMAL_ZONE_0_PATH = "/sys/class/thermal/thermal_zone0/temp"
        private const val THERMAL_MILLI_CELSIUS_THRESHOLD = 1000
        private const val THERMAL_ENABLE_C = 75
        private const val THERMAL_DISABLE_C = 65

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        // Aumentado a 2 para evitar que un solo file-lock bloquee el watchdog completo
        private val thermalDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(2)
    }
}
