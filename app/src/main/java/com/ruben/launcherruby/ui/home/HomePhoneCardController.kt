package com.ruben.launcherruby.ui.home

import android.text.TextUtils
import android.view.View
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.features.phone.CallCardMode
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.ui.home.music.MusicPanelContrastPolicy
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Gobierna la phone card de Card y Classic: cuando el servicio BT del OEM reporta una llamada,
 * oculta el music widget y muestra la card con nombre/numero/estado. Al colgar, revierte.
 *
 * Fase A — informativa: NO ofrece contestar/colgar (eso es control y exige validacion en la
 * radio real). Solo refleja lo que ya capturamos en JancarBluetoothClient.
 *
 * Fondo: misma logica que la musica (ThemeManager + AnimatedGradientView) pero SIN el tinte
 * por portada (canvasMode), porque en una llamada no hay caratula.
 *
 * En los layouts sin phoneWidget, render() es un no-op seguro.
 */
class HomePhoneCardController(
    private val phoneWidgetProvider: () -> View?,
    private val musicWidgetProvider: () -> View?,
    private val animatedBgProvider: () -> AnimatedGradientView?,
    private val statusProvider: () -> TextView?,
    private val primaryProvider: () -> TextView?,
    private val secondaryProvider: () -> TextView?,
    private val themeNameProvider: () -> String?,
    private val motionAmbientProvider: () -> Boolean,
    private val thermalLevelProvider: () -> ThermalLevel,
    private val motionSuppressedBySpeedProvider: () -> Boolean,
    private val onVisibilityChanged: () -> Unit = {},
    private val callStates: () -> Flow<CallCardState> = {
        HomePhoneCallPreview.overlay(JancarBluetoothClient.snapshot.map {
            CallCardState.from(it.callStatus, it.callNumber, it.callName)
        })
    },
    private val setBackgroundAnimation: (Boolean) -> Unit = { shouldAnimate ->
        animatedBgProvider()?.let { background ->
            if (shouldAnimate) background.reanudarAnimador() else background.pausarAnimador()
        }
    },
    private val isHostAlive: () -> Boolean = { true },
    private val showMusicWidget: () -> Boolean = { true },
    private val onMusicVisibilityChanged: () -> Unit = {}
) {
    private var job: Job? = null
    private var generation = 0L
    private var activeGeneration: Long? = null
    private var collectionActive = false
    private var resumed = false
    private var destroyed = false
    private var lastState = CallCardState.HIDDEN

    /** Empieza a observar el estado de llamada. Llamar con un scope de Main (lifecycleScope). */
    fun start(scope: CoroutineScope) {
        if (destroyed || !isHostAlive() || activeGeneration != null) return

        val session = ++generation
        activeGeneration = session
        collectionActive = false
        // Do not let a previous call card authorize motion before this session's replay.
        lastState = CallCardState.HIDDEN

        val startedJob = scope.launch {
            if (!isCurrentSession(session)) return@launch
            collectionActive = true
            try {
                callStates().distinctUntilChanged().collect { state ->
                    if (isCurrentSession(session)) render(state)
                }
            } finally {
                finishCollection(session)
            }
        }

        // Unconfined/Main.immediate can finish or cancel the launch before it returns. Never
        // retain that completed Job as the owner of a future session.
        if (isCurrentSession(session) && startedJob.isActive) {
            job = startedJob
        } else {
            startedJob.cancel()
            finishCollection(session)
        }
    }

    fun onResume() {
        if (destroyed) return
        resumed = true
        onMotionPolicyChanged()
    }

    fun onPause() {
        if (destroyed) return
        resumed = false
        setBackgroundAnimation(false)
    }

    fun stop() {
        if (destroyed) return
        resumed = false
        generation++
        activeGeneration = null
        collectionActive = false
        lastState = CallCardState.HIDDEN
        val currentJob = job
        job = null
        currentJob?.cancel()
        // Al pausar, deja de animar el fondo de la card (ahorro CPU en idle).
        setBackgroundAnimation(false)
    }

    fun onDestroy() {
        if (destroyed) return
        stop()
        destroyed = true
    }

    fun onMotionPolicyChanged() {
        if (destroyed) return
        applyBackgroundMotion()
    }

    private fun finishCollection(session: Long) {
        if (!isCurrentSession(session)) return
        collectionActive = false
        activeGeneration = null
        job = null
        setBackgroundAnimation(false)
    }

    fun refreshVisibility() {
        if (destroyed) return
        val musicChanged = updateMusicVisibility(phoneWidgetProvider())
        onVisibilityChanged()
        if (musicChanged) onMusicVisibilityChanged()
    }

    private fun updateMusicVisibility(phone: View?): Boolean {
        val widget = musicWidgetProvider() ?: return false
        val visibility = if (showMusicWidget() && (phone == null || !lastState.visible)) View.VISIBLE else View.GONE
        if (widget.visibility == visibility) return false
        widget.visibility = visibility
        return true
    }

    private fun render(state: CallCardState) {
        val phone = phoneWidgetProvider()
        if (phone == null) {
            lastState = CallCardState.HIDDEN
            val musicChanged = updateMusicVisibility(null)
            setBackgroundAnimation(false)
            onVisibilityChanged()
            if (musicChanged) onMusicVisibilityChanged()
            return
        }
        lastState = state
        val musicChanged = updateMusicVisibility(phone)

        if (!state.visible) {
            phone.visibility = View.GONE
            statusProvider()?.let { if (it.text.isNotEmpty()) it.text = "" }
            setBackgroundAnimation(false)
            onVisibilityChanged()
            if (musicChanged) onMusicVisibilityChanged()
            return
        }

        // Hay llamada: la card sustituye a la musica.

        primaryProvider()?.apply {
            ellipsize = if (state.primaryIsNumber) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END
            textDirection = if (state.primaryIsNumber) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_FIRST_STRONG
            if (!TextUtils.equals(text, state.primary)) text = state.primary
        }
        secondaryProvider()?.apply {
            if (!TextUtils.equals(text, state.secondary)) text = state.secondary
            visibility = if (state.secondary.isBlank()) View.GONE else View.VISIBLE
        }

        // Fondo temático identico al de la musica, sin tinte de portada (no canvasMode).
        animatedBgProvider()?.let { bg ->
            val colors = ThemeManager.getThemeColors(themeNameProvider())
            bg.setMaxColorChannel(MusicPanelContrastPolicy.MAX_SURFACE_CHANNEL)
            bg.setColores(colors.primary, colors.secondary)
            applyBackgroundMotion()
        }

        phone.visibility = View.VISIBLE
        onVisibilityChanged()
        renderStatus(phone, state.mode)
        if (musicChanged) onMusicVisibilityChanged()
    }

    private fun renderStatus(phone: View, mode: CallCardMode) {
        val status = statusProvider() ?: return
        val label = when (mode) {
            CallCardMode.INCOMING -> "Llamada entrante"
            CallCardMode.OUTGOING -> "Llamando…"
            CallCardMode.ACTIVE   -> "En llamada"
            CallCardMode.HIDDEN   -> ""
        }
        if (TextUtils.equals(status.text, label)) return
        if (!phone.isAttachedToWindow) {
            status.text = label
            return
        }
        // The live region needs bounds, even if only the status text changed.
        phone.doOnPreDraw {
            if (collectionActive && lastState.mode == mode && it.isShown && isHostAlive() &&
                !TextUtils.equals(status.text, label)
            ) {
                status.text = label
            }
        }
        phone.invalidate()
    }

    private fun isCurrentSession(session: Long): Boolean =
        !destroyed && activeGeneration == session

    private fun applyBackgroundMotion() {
        val shouldAnimate =
            !destroyed &&
                resumed &&
                collectionActive &&
                isHostAlive() &&
                lastState.visible &&
                phoneWidgetProvider() != null &&
                motionAmbientProvider() &&
                thermalLevelProvider() != ThermalLevel.HOT &&
                !motionSuppressedBySpeedProvider()
        setBackgroundAnimation(shouldAnimate)
    }
}
