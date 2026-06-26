package com.ruben.launcherruby.ui.home

import android.view.View
import android.widget.TextView
import com.ruben.launcherruby.core.diagnostics.FrameMetricsLogger
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.features.phone.CallCardMode
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.hardware.canbus.JancarBluetoothClient
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Gobierna la phone card del modo "card": cuando el servicio BT del OEM reporta una llamada,
 * oculta el music widget y muestra la card con nombre/numero/estado. Al colgar, revierte.
 *
 * Fase A — informativa: NO ofrece contestar/colgar (eso es control y exige validacion en la
 * radio real). Solo refleja lo que ya capturamos en JancarBluetoothClient.
 *
 * Fondo: misma logica que la musica (ThemeManager + AnimatedGradientView) pero SIN el tinte
 * por portada (canvasMode), porque en una llamada no hay caratula.
 *
 * Solo el modo "card" tiene phoneWidget; en el resto phoneWidgetProvider() devuelve null y
 * render() es un no-op seguro.
 */
class HomePhoneCardController(
    private val phoneWidgetProvider: () -> View?,
    private val musicWidgetProvider: () -> View?,
    private val animatedBgProvider: () -> AnimatedGradientView?,
    private val statusProvider: () -> TextView?,
    private val primaryProvider: () -> TextView?,
    private val secondaryProvider: () -> TextView?,
    private val themeNameProvider: () -> String?,
    private val motionAmbientProvider: () -> Boolean
) {
    private var job: Job? = null

    /** Empieza a observar el estado de llamada. Llamar con un scope de Main (lifecycleScope). */
    fun start(scope: CoroutineScope) {
        job?.cancel()
        job = scope.launch {
            JancarBluetoothClient.snapshot.collect { snap ->
                render(CallCardState.from(snap.callStatus, snap.callNumber, snap.callName))
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        // Al pausar, deja de animar el fondo de la card (ahorro CPU en idle).
        animatedBgProvider()?.pausarAnimador()
    }

    private fun render(state: CallCardState) {
        val phone = phoneWidgetProvider() ?: return // este modo no tiene phone card

        if (!state.visible) {
            phone.visibility = View.GONE
            animatedBgProvider()?.pausarAnimador()
            musicWidgetProvider()?.visibility = View.VISIBLE
            // Sin llamada: los frames vuelven a atribuirse al dashboard (FrameMetricsLogger).
            FrameMetricsLogger.setSection(FrameMetricsLogger.SECTION_DASHBOARD)
            return
        }

        // Hay llamada: la card sustituye a la musica.
        musicWidgetProvider()?.visibility = View.GONE
        // Atribuye los frames a la phone card para medir su coste real (claude_proposal 2026-06-26).
        FrameMetricsLogger.setSection(FrameMetricsLogger.SECTION_PHONE_CARD)

        statusProvider()?.text = when (state.mode) {
            CallCardMode.INCOMING -> "Llamada entrante"
            CallCardMode.OUTGOING -> "Llamando…"
            CallCardMode.ACTIVE   -> "En llamada"
            CallCardMode.HIDDEN   -> ""
        }
        primaryProvider()?.text = state.primary
        secondaryProvider()?.apply {
            text = state.secondary
            visibility = if (state.secondary.isBlank()) View.GONE else View.VISIBLE
        }

        // Fondo temático identico al de la musica, sin tinte de portada (no canvasMode).
        animatedBgProvider()?.let { bg ->
            val colors = ThemeManager.getThemeColors(themeNameProvider())
            bg.setColores(colors.primary, colors.secondary)
            if (motionAmbientProvider()) bg.reanudarAnimador() else bg.pausarAnimador()
        }

        phone.visibility = View.VISIBLE
    }
}
