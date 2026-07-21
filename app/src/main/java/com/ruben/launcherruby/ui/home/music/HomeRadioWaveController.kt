package com.ruben.launcherruby.ui.home.music

import android.view.View
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.views.RadioWaveView
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Visualizador de onda de radio, extraído de HomeActivity.
 *
 * La onda es el único indicador "vivo" de la radio (no hay carátula ni barra de
 * progreso), por eso se rige solo por `waveMode` (off/simulated/reactive) y no por el
 * toggle decorativo de música. Posee su propio `stopJob` (margen de gracia para no
 * reiniciar la animación entre estados "pausado" breves que publican algunas radios).
 *
 * El permiso de micrófono (modo reactive) lo gestiona la Activity: el controller pide
 * el estado por [hasAudioPermission] y delega la solicitud en [requestAudioPermissionOnce];
 * cuando se concede, la Activity vuelve a llamar [gestionar].
 *
 * Threading: Main-only.
 *
 * @param waveMode                  modo configurado (off/simulated/reactive).
 * @param hasAudioPermission        RECORD_AUDIO concedido.
 * @param audioSessionId            session id para el Visualizer (modo reactive).
 * @param requestAudioPermissionOnce pide el permiso una sola vez (la Activity recuerda si ya se pidió).
 */
class HomeRadioWaveController(
    private val views: HomeViews,
    private val scope: LifecycleCoroutineScope,
    private val musicManager: MusicManager,
    private val waveMode: () -> String,
    private val hasAudioPermission: () -> Boolean,
    private val audioSessionId: () -> Int,
    private val requestAudioPermissionOnce: () -> Unit
) {
    private var stopJob: Job? = null
    private var thermalLevel = ThermalLevel.NORMAL

    fun gestionar(
        state: MusicManager.MusicState,
        requestPermissionIfMissing: Boolean = true
    ) {
        val wv = views.radioWaveView ?: return
        val frameIntervalMs = ThermalRenderBudget.intervalMs(thermalLevel)
        if (frameIntervalMs == null) {
            ocultar(wv)
            return
        }
        wv.setFrameIntervalMs(frameIntervalMs)
        val esRadio = musicManager.esRadioActiva()
        val modo = waveMode()

        // La onda solo aparece en radio. Se desacopla del toggle de rendimiento motion.fft
        // y se rige solo por waveMode (off = sin onda). El modo simulado por defecto es
        // barato (LUT senoidal, sin Visualizer ni micro).
        if (!esRadio || modo == "off") {
            ocultar(wv)
            return
        }

        // Algunas radios publican breves estados "pausado" entre actualizaciones de
        // metadatos. Mantener la onda durante ese margen evita que el suavizado vuelva a
        // cero y parezca que la animación se reinicia.
        if (!state.reproduciendo) {
            programarParada(wv)
            return
        }

        stopJob?.cancel()
        stopJob = null
        wv.visibility = View.VISIBLE
        if (modo == "reactive") {
            iniciarReactivo(wv, requestPermissionIfMissing)
        } else {
            wv.iniciar()
        }
    }

    /** Oculta la onda (también lo usa el path reduce-motion por velocidad). */
    fun ocultar() {
        views.radioWaveView?.let(::ocultar)
    }

    fun setThermalLevel(level: ThermalLevel) {
        if (thermalLevel == level) return
        thermalLevel = level
        if (level == ThermalLevel.HOT) {
            ocultar()
        }
    }

    /** Cancela el margen de gracia y detiene la onda (onPause/onDestroy). */
    fun detener() {
        stopJob?.cancel()
        stopJob = null
        views.radioWaveView?.detener()
    }

    private fun ocultar(wv: RadioWaveView) {
        stopJob?.cancel()
        stopJob = null
        wv.detener()
        wv.visibility = View.GONE
    }

    private fun programarParada(wv: RadioWaveView) {
        if (stopJob?.isActive == true) return
        stopJob = scope.launch {
            delay(RADIO_WAVE_STOP_GRACE_MS)
            if (!musicManager.esRadioActiva() || !musicManager.state.value.reproduciendo) {
                wv.detener()
                wv.visibility = View.GONE
            }
            if (stopJob == coroutineContext[Job]) stopJob = null
        }
    }

    private fun iniciarReactivo(wv: RadioWaveView, requestPermissionIfMissing: Boolean) {
        if (hasAudioPermission()) {
            wv.iniciarConVisualizer(audioSessionId())
            return
        }
        wv.iniciar()
        if (requestPermissionIfMissing) requestAudioPermissionOnce()
    }

    private companion object {
        private const val RADIO_WAVE_STOP_GRACE_MS = 1_200L
    }
}
