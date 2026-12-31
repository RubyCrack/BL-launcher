package com.ruben.launcherruby.ui.home.music

import android.animation.ValueAnimator
import android.view.View
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Android output and scheduling boundary; all calls are main-thread only. */
interface HomeRadioWavePort {
    fun currentMusicState(): MusicManager.MusicState
    fun isWaveAvailable(): Boolean
    fun isRadioActive(): Boolean
    fun isNativeRadioSourceActive(): Boolean
    fun waveMode(): String
    fun hasAudioPermission(): Boolean
    fun audioSessionId(): Int
    fun requestAudioPermissionOnce()
    fun show()
    fun hide()
    fun stop()
    fun setFrameIntervalMs(intervalMs: Long)
    fun areAnimatorsEnabled(): Boolean = true
    fun startSimulated()
    fun startVisualizer(audioSessionId: Int)
    fun setThermalGlowAllowedByTemperature(allowed: Boolean) = Unit
    fun scheduleDelayedStop(delayMs: Long, onExpired: () -> Unit)
    fun cancelDelayedStop()
    fun setAnimatorScaleChangeListener(listener: ((Boolean) -> Unit)?) = Unit
}

/**
 * Owns radio-wave eligibility and the brief paused-metadata grace period.
 * Every entry point (music, theme, permissions, reverse) goes through gestionar.
 * Safety suppression releases resources immediately; it never uses the grace period.
 */
class HomeRadioWaveController(
    private val port: HomeRadioWavePort,
    private val environment: () -> Environment
) {
    init {
        port.setAnimatorScaleChangeListener(::onAnimatorScaleChanged)
    }

    constructor(
        views: HomeViews,
        scope: LifecycleCoroutineScope,
        musicManager: MusicManager,
        waveMode: () -> String,
        hasAudioPermission: () -> Boolean,
        audioSessionId: () -> Int,
        requestAudioPermissionOnce: () -> Unit,
        environment: () -> Environment
    ) : this(
        AndroidHomeRadioWavePort(
            views, scope, musicManager, waveMode, hasAudioPermission,
            audioSessionId, requestAudioPermissionOnce
        ),
        environment
    )

    data class Environment(
        val hostAvailable: Boolean = true,
        val startupMotionAllowed: Boolean = true,
        val ambientMotionEnabled: Boolean = true,
        val suppressedBySpeed: Boolean = false,
        val reverseActive: Boolean = false
    )

    private var resumed = false
    private var destroyed = false
    private var thermalLevel = ThermalLevel.NORMAL
    private var stopPending = false
    private var stopGeneration = 0L

    /** Called only after Home's profile and presentation restoration succeeds. */
    fun onResume() {
        if (destroyed) return
        resumed = true
        gestionar(port.currentMusicState())
    }

    fun gestionar(state: MusicManager.MusicState) {
        if (destroyed || !allowsWave() || !port.areAnimatorsEnabled()) {
            ocultar()
            return
        }
        if (!port.isWaveAvailable()) {
            cancelPendingStop()
            return
        }
        val frameIntervalMs = ThermalRenderBudget.intervalMs(thermalLevel)
        if (frameIntervalMs == null) {
            ocultar()
            return
        }
        port.setFrameIntervalMs(frameIntervalMs)
        val mode = port.waveMode()
        if (!port.isRadioActive() || mode == "off") {
            ocultar()
            return
        }
        // Native FM may have no Android MediaSession. The OEM source is authoritative.
        if (!state.reproduciendo && !port.isNativeRadioSourceActive()) {
            scheduleStop()
            return
        }
        cancelPendingStop()
        port.show()
        if (mode == "reactive" && port.hasAudioPermission()) {
            port.startVisualizer(port.audioSessionId())
        } else {
            port.startSimulated()
            if (mode == "reactive") port.requestAudioPermissionOnce()
        }
    }

    private fun onAnimatorScaleChanged(enabled: Boolean) {
        if (enabled) gestionar(port.currentMusicState()) else ocultar()
    }

    /** Suppression keeps lifecycle eligibility so a later safe state can recover. */
    fun ocultar() {
        cancelPendingStop()
        if (port.isWaveAvailable()) {
            port.stop()
            port.hide()
        }
    }

    fun setThermalLevel(level: ThermalLevel) {
        if (destroyed || thermalLevel == level) return
        thermalLevel = level
        port.setThermalGlowAllowedByTemperature(level == ThermalLevel.NORMAL)
        if (level == ThermalLevel.HOT) {
            ocultar()
        } else if (resumed) {
            gestionar(port.currentMusicState())
        }
    }

    /** Close eligibility before cleanup: late STARTED collectors must not restart it. */
    fun detener() {
        resumed = false
        ocultar()
    }

    fun onDestroy() {
        destroyed = true
        port.setAnimatorScaleChangeListener(null)
        detener()
    }

    private fun allowsWave(): Boolean {
        if (!resumed) return false
        val current = environment()
        return current.hostAvailable && current.startupMotionAllowed && current.ambientMotionEnabled &&
            !current.reverseActive && !current.suppressedBySpeed &&
            thermalLevel != ThermalLevel.HOT
    }

    private fun cancelPendingStop() {
        if (!stopPending) return
        stopPending = false
        stopGeneration++
        port.cancelDelayedStop()
    }

    private fun scheduleStop() {
        if (stopPending) return
        stopPending = true
        val generation = ++stopGeneration
        port.scheduleDelayedStop(RADIO_WAVE_STOP_GRACE_MS) {
            // A canceled callback from a previous foreground session is harmless.
            if (!stopPending || generation != stopGeneration) return@scheduleDelayedStop
            stopPending = false
            if (!allowsWave() || !port.isRadioActive() ||
                (!port.currentMusicState().reproduciendo && !port.isNativeRadioSourceActive())) {
                ocultar()
            }
        }
    }

    private companion object {
        const val RADIO_WAVE_STOP_GRACE_MS = 1_200L
    }
}

private class AndroidHomeRadioWavePort(
    private val views: HomeViews,
    private val scope: LifecycleCoroutineScope,
    private val musicManager: MusicManager,
    private val mode: () -> String,
    private val permission: () -> Boolean,
    private val sessionId: () -> Int,
    private val requestPermission: () -> Unit
) : HomeRadioWavePort {
    private var stopJob: Job? = null
    private var animatorScaleChangeListener: ((Boolean) -> Unit)? = null
    private var observedWaveView: com.ruben.launcherruby.ui.views.RadioWaveView? = null
    private var thermalGlowAllowed = true

    private fun wave() = views.radioWaveView?.also { current ->
        val previous = observedWaveView
        if (previous !== current) {
            previous?.setAnimatorScaleChangeListener(null)
            observedWaveView = current
            current.setThermalGlowAllowedByTemperature(thermalGlowAllowed)
        }
        current.setAnimatorScaleChangeListener(animatorScaleChangeListener)
    } ?: run {
        observedWaveView?.setAnimatorScaleChangeListener(null)
        observedWaveView = null
        null
    }

    override fun currentMusicState() = musicManager.state.value
    override fun isWaveAvailable() = wave() != null
    override fun isRadioActive() = musicManager.esRadioActiva() || JancarMediaSourceClient.isRadioActive
    override fun isNativeRadioSourceActive() = JancarMediaSourceClient.isRadioActive
    override fun waveMode() = mode()
    override fun hasAudioPermission() = permission()
    override fun audioSessionId() = sessionId()
    override fun requestAudioPermissionOnce() = requestPermission()
    override fun show() { wave()?.visibility = View.VISIBLE }
    override fun hide() { wave()?.visibility = View.GONE }
    override fun stop() { wave()?.detener() }
    override fun setFrameIntervalMs(intervalMs: Long) {
        wave()?.setFrameIntervalMs(intervalMs)
    }
    override fun areAnimatorsEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled()
    override fun startSimulated() { wave()?.iniciar() }
    override fun startVisualizer(audioSessionId: Int) {
        wave()?.iniciarConVisualizer(audioSessionId)
    }
    override fun setThermalGlowAllowedByTemperature(allowed: Boolean) {
        thermalGlowAllowed = allowed
        wave()?.setThermalGlowAllowedByTemperature(allowed)
    }
    override fun setAnimatorScaleChangeListener(listener: ((Boolean) -> Unit)?) {
        animatorScaleChangeListener = listener
        wave()
    }
    override fun scheduleDelayedStop(delayMs: Long, onExpired: () -> Unit) {
        stopJob = scope.launch {
            try {
                delay(delayMs)
                onExpired()
            } finally {
                if (stopJob == coroutineContext[Job]) stopJob = null
            }
        }
    }
    override fun cancelDelayedStop() {
        stopJob?.cancel()
        stopJob = null
    }
}
