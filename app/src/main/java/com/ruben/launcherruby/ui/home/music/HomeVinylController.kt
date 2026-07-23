package com.ruben.launcherruby.ui.home.music

import android.os.SystemClock
import android.view.View
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomePrefsCache
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.pow

/**
 * HomeVinylController — gestiona el efecto de rotación de vinilo sobre la card de álbum.
 *
 * Extraído de HomeActivity (paso 2 del troceado) para aislar el estado y la lógica del vinilo
 * (8 variables de estado, 12 funciones, 14 constantes) del resto de la Activity.
 *
 * Entrada:
 *   - [onMusicStateChanged]: llamar en cada nuevo MusicState para actualizar velocidad y hold.
 *   - [onNewAlbumArt]: llamar cuando llega (o desaparece) una nueva carátula.
 *   - [onPreferenceChanged]: llamar tras refrescar prefs para aplicar vinilo/cuadrado al instante.
 *   - [onPause] / [onDestroy]: delegar los callbacks de ciclo de vida de la Activity.
 *
 * Sin dependencias de Context ni de View directas salvo la card recibida via [cardProvider].
 * El [cardProvider] permite resolver la view en el momento de uso (post-inflate) sin retener
 * una referencia propia a la jerarquía de vistas.
 */
class HomeVinylController(
    private val lifecycleScope: LifecycleCoroutineScope,
    private val prefsCache: HomePrefsCache,
    private val cardProvider: () -> MaterialCardView?,
    private val stateProvider: () -> MusicManager.MusicState?,
    private val timestampProvider: () -> Long,
    private val isActivityDestroyed: () -> Boolean,
    private val motionAllowed: () -> Boolean = { true }
) {
    private var vinylSpinJob: Job? = null
    private var vinylEaseBackJob: Job? = null
    private var vinylSpeedHoldUntilMs = 0L
    private var vinylEndHoldUntilMs = 0L
    private var vinylCurrentSpeed = VINYL_NORMAL_SPEED
    private var vinylTargetSpeed = VINYL_NORMAL_SPEED
    private var vinylLastFrameMs = 0L
    private var lastVinylSpinUpMs = 0L
    private var thermalLevel = ThermalLevel.NORMAL

    // ── Puntos de entrada públicos ────────────────────────────────────────

    fun onMusicStateChanged(state: MusicManager.MusicState) {
        extenderHoldViniloTrasPausa(state)
        actualizarEfectoVinilo(debeGirarVinilo(state))
    }

    /**
     * Llamar cuando llega (hasBitmap=true) o desaparece (hasBitmap=false) una carátula.
     * Con bitmap real: intenta mantener el impulso del vinilo durante la transición de portada.
     * En ambos casos: sincroniza velocidad y giro con el estado de música actual.
     */
    fun onNewAlbumArt(hasBitmap: Boolean) {
        if (hasBitmap) mantenerImpulsoViniloSiHayTransicion()
        val state = stateProvider()
        state?.let(::extenderHoldViniloTrasPausa)
        actualizarEfectoVinilo(state?.let(::debeGirarVinilo) == true)
    }

    fun onPreferenceChanged() {
        val state = stateProvider()
        actualizarEfectoVinilo(state?.let(::debeGirarVinilo) == true)
    }

    fun setThermalLevel(level: ThermalLevel) {
        if (thermalLevel == level) return
        thermalLevel = level
        if (level == ThermalLevel.HOT) {
            pausarVinylSpin(cardProvider())
        }
    }

    fun onPause() {
        pausarVinylSpin(cardProvider())
        vinylEaseBackJob?.cancel()
        vinylEaseBackJob = null
    }

    fun onDestroy() {
        vinylSpinJob?.cancel()
        vinylSpinJob = null
        vinylEaseBackJob?.cancel()
        vinylEaseBackJob = null
    }

    // ── Lógica interna ────────────────────────────────────────────────────

    private fun actualizarEfectoVinilo(reproduciendo: Boolean) {
        val card = cardProvider() ?: return
        if (!motionAllowed()) {
            pausarVinylSpin(card)
            return
        }
        if (thermalLevel == ThermalLevel.HOT) {
            pausarVinylSpin(card)
            return
        }
        if (prefsCache.vinylEffect) {
            val radius = card.height.toFloat() / 2f
            if (radius > 0) card.radius = radius
            if (reproduciendo) iniciarVinylSpin(card) else pausarVinylSpin(card)
        } else {
            detenerVinylSpin(card, resetRotation = true)
            card.radius = 24f * card.resources.displayMetrics.density
        }
    }

    private fun iniciarVinylSpin(card: MaterialCardView) {
        if (vinylSpinJob?.isActive == true) return
        card.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        vinylLastFrameMs = SystemClock.elapsedRealtime()
        vinylSpinJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            try {
                while (isActive) {
                    val state = stateProvider()
                    if (state != null) {
                        extenderHoldViniloTrasPausa(state)
                        if (!debeGirarVinilo(state)) break
                    }
                    actualizarVelocidadViniloDesdeEstadoActual()

                    val now = SystemClock.elapsedRealtime()
                    val deltaMs = (now - vinylLastFrameMs).coerceIn(0L, VINYL_FRAME_DELTA_MAX_MS)
                    vinylLastFrameMs = now
                    val smoothing = 1f - (1f - VINYL_SPEED_SMOOTHING_60_FPS)
                        .pow(deltaMs / VINYL_BASE_FRAME_MS)
                    vinylCurrentSpeed += (vinylTargetSpeed - vinylCurrentSpeed) * smoothing
                    card.rotation = (card.rotation + VINYL_BASE_DEGREES_PER_MS * vinylCurrentSpeed * deltaMs) % 360f
                    val frameIntervalMs = ThermalRenderBudget.intervalMs(thermalLevel) ?: break
                    delay(frameIntervalMs)
                }
            } finally {
                if (vinylSpinJob == coroutineContext[Job]) {
                    card.setLayerType(View.LAYER_TYPE_NONE, null)
                    vinylSpinJob = null
                }
            }
        }
    }

    private fun pausarVinylSpin(card: MaterialCardView?) {
        vinylSpinJob?.cancel()
        vinylSpinJob = null
        card?.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    private fun detenerVinylSpin(card: MaterialCardView?, resetRotation: Boolean) {
        pausarVinylSpin(card)
        vinylTargetSpeed = VINYL_NORMAL_SPEED
        vinylCurrentSpeed = VINYL_NORMAL_SPEED
        vinylSpeedHoldUntilMs = 0L
        vinylEndHoldUntilMs = 0L
        if (resetRotation) card?.rotation = 0f
    }

    private fun debeGirarVinilo(state: MusicManager.MusicState): Boolean {
        val now = SystemClock.elapsedRealtime()
        return state.reproduciendo || now < vinylEndHoldUntilMs || now < vinylSpeedHoldUntilMs
    }

    private fun extenderHoldViniloTrasPausa(state: MusicManager.MusicState) {
        if (state.reproduciendo) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVinylSpinUpMs > VINYL_END_RECENT_SPIN_MS) return
        val holdUntil = now + VINYL_END_HOLD_MS
        vinylEndHoldUntilMs = maxOf(vinylEndHoldUntilMs, holdUntil)
        vinylSpeedHoldUntilMs = maxOf(vinylSpeedHoldUntilMs, holdUntil)
        ajustarVelocidadObjetivoVinilo(vinylTargetSpeed.coerceAtLeast(VINYL_HANDOFF_SPEED))
    }

    private fun actualizarVelocidadViniloDesdeEstadoActual() {
        val state = stateProvider() ?: return
        if (state.duracion <= 0L) {
            actualizarVelocidadVinilo(state, posicionActual = 0L)
            return
        }
        actualizarVelocidadVinilo(state, calcularPosicionMusicaActual(state))
    }

    private fun calcularPosicionMusicaActual(state: MusicManager.MusicState): Long =
        (state.posicion + (SystemClock.elapsedRealtime() - timestampProvider()))
            .coerceAtMost(state.duracion)
            .coerceAtLeast(0L)

    private fun actualizarVelocidadVinilo(state: MusicManager.MusicState, posicionActual: Long) {
        val now = SystemClock.elapsedRealtime()
        if (!prefsCache.vinylEffect || !state.reproduciendo || state.duracion <= 0L) {
            if (now >= vinylSpeedHoldUntilMs && now >= vinylEndHoldUntilMs) {
                ajustarVelocidadObjetivoVinilo(VINYL_NORMAL_SPEED)
            }
            return
        }
        val restante = (state.duracion - posicionActual).coerceAtLeast(0L)
        val velocidadObjetivo = if (restante <= VINYL_SPIN_UP_WINDOW_MS) {
            lastVinylSpinUpMs = now
            if (restante <= VINYL_END_HOLD_ARM_MS) {
                val holdUntil = now + VINYL_END_HOLD_MS
                vinylEndHoldUntilMs = maxOf(vinylEndHoldUntilMs, holdUntil)
                vinylSpeedHoldUntilMs = maxOf(vinylSpeedHoldUntilMs, holdUntil)
            }
            val avance = 1.0 - (restante.toDouble() / VINYL_SPIN_UP_WINDOW_MS.toDouble())
            VINYL_NORMAL_SPEED + ((VINYL_MAX_SPEED - VINYL_NORMAL_SPEED) * curvaExponencialVinilo(avance)).toFloat()
        } else if (now < vinylSpeedHoldUntilMs) {
            return
        } else {
            VINYL_NORMAL_SPEED
        }
        ajustarVelocidadObjetivoVinilo(velocidadObjetivo)
    }

    private fun curvaExponencialVinilo(avance: Double): Double {
        val t = avance.coerceIn(0.0, 1.0)
        return (1.0 - exp(-VINYL_EXPONENTIAL_STRENGTH * t)) / (1.0 - exp(-VINYL_EXPONENTIAL_STRENGTH))
    }

    private fun ajustarVelocidadObjetivoVinilo(speed: Float) {
        vinylTargetSpeed = speed.coerceIn(VINYL_NORMAL_SPEED, VINYL_MAX_SPEED)
    }

    private fun mantenerImpulsoViniloSiHayTransicion() {
        val now = SystemClock.elapsedRealtime()
        val viniloActivo = vinylSpinJob?.isActive == true || now < vinylEndHoldUntilMs
        if (!prefsCache.vinylEffect || !viniloActivo || now - lastVinylSpinUpMs > VINYL_HANDOFF_RECENT_MS) return

        vinylSpeedHoldUntilMs = now + VINYL_HANDOFF_HOLD_MS
        ajustarVelocidadObjetivoVinilo(vinylTargetSpeed.coerceAtLeast(VINYL_HANDOFF_SPEED))
        vinylEaseBackJob?.cancel()
        vinylEaseBackJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            delay(VINYL_HANDOFF_HOLD_MS)
            if (isActive && !isActivityDestroyed()) {
                vinylSpeedHoldUntilMs = 0L
                ajustarVelocidadObjetivoVinilo(VINYL_NORMAL_SPEED)
            }
        }
    }

    companion object {
        private const val VINYL_BASE_DEGREES_PER_MS = 360f / 18_000f
        private const val VINYL_NORMAL_SPEED = 1f
        private const val VINYL_MAX_SPEED = 3.5f
        private const val VINYL_HANDOFF_SPEED = 2.75f
        private const val VINYL_SPEED_SMOOTHING_60_FPS = 0.18f
        private const val VINYL_BASE_FRAME_MS = 16.6667f
        private const val VINYL_EXPONENTIAL_STRENGTH = 2.4
        private const val VINYL_SPIN_UP_WINDOW_MS = 10_000L
        private const val VINYL_HANDOFF_HOLD_MS = 3_000L
        private const val VINYL_HANDOFF_RECENT_MS = 7_000L
        private const val VINYL_END_HOLD_ARM_MS = 1_500L
        private const val VINYL_END_HOLD_MS = 6_000L
        private const val VINYL_END_RECENT_SPIN_MS = 7_000L
        private const val VINYL_FRAME_DELTA_MAX_MS = 50L
    }
}
