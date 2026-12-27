package com.ruben.launcherruby.ui.home.map

import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ruben.launcherruby.features.maps.location.LocationFusionAdapter
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger

internal interface FusionTickerScheduler {
    fun postDelayed(task: Runnable, delayMs: Long)
    fun removeCallbacks(task: Runnable)
}

private class MainLooperFusionTickerScheduler : FusionTickerScheduler {
    private val handler = Handler(Looper.getMainLooper())

    override fun postDelayed(task: Runnable, delayMs: Long) {
        handler.postDelayed(task, delayMs)
    }

    override fun removeCallbacks(task: Runnable) {
        handler.removeCallbacks(task)
    }
}

/**
 * Dueño de la fusión GPS+velocidad del mapa de Home, extraído de HomeActivity para
 * que la Activity no cargue ni el adapter ni el ciclo de vida del ticker.
 *
 * Dos caminos, un único estado de fusión compartido en el adapter:
 *  - [onGpsLocation] (P1): cada fix GPS real → veto de saltos imposibles + filtro
 *    complementario. Con la fusión OFF es passthrough exacto (resetea estado para que
 *    un re-ON arranque limpio, sin vetar el primer fix contra una posición vieja).
 *  - ticker P2 ([start]/[stop]): permanece dormido mientras llegan fixes válidos (~1 Hz)
 *    y solo activa dead-reckoning a 2 Hz si falta señal GPS (>1,2 s, p.ej. túneles),
 *    evitando ticks sintéticos e IPC extra durante conducción normal.
 *
 * Velocidad: el adapter usa la del CAN/OBD si existe; en este hardware el CAN no la
 * entrega ni en marcha, así que cae a la del propio fix GPS (ver LocationFusionAdapter).
 *
 * Threading: Main-only (callback GPS + ticker en el looper principal).
 *
 * @param isFusionEnabled        relee el flag en caliente (toggle de Settings sin reiniciar).
 * @param vehicleSpeedSample     velocidad CAN/OBD con timestamp monotónico real, o null.
 * @param isReverse              true si el coche está en marcha atrás; el motor congela (HOLD).
 * @param applyRealLocation      aplica un fix real (p.ej. modo noche + mapa).
 * @param applyPredictedLocation aplica una posición predicha del ticker (solo mapa).
 */
class HomeMapFusionController internal constructor(
    private val isFusionEnabled: () -> Boolean,
    vehicleSpeedSample: () -> com.ruben.launcherruby.features.maps.location.SpeedSample?,
    isReverse: () -> Boolean = { false },
    private val applyRealLocation: (Location) -> Unit,
    private val applyPredictedLocation: (Location) -> Unit,
    private val ticker: FusionTickerScheduler = MainLooperFusionTickerScheduler(),
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime
) {
    private val adapter = LocationFusionAdapter(
        vehicleSpeedSample = vehicleSpeedSample,
        isReverse = isReverse,
        elapsedRealtimeMs = elapsedRealtimeMs
    )

    private var started = false
    private var tickArmed = false
    private val transitionGate = FusionStateTransitionGate()
    private val tickRunnable: Runnable = Runnable {
        tickArmed = false
        if (!started) return@Runnable
        if (!isFusionEnabled()) {
            resetFusionState()
            return@Runnable
        }
        val predicted = adapter.predict()
        recordFusionTransition()
        if (predicted != null) {
            applyPredictedLocation(predicted)
            scheduleNextTick(TUNNEL_TICK_MS)
        }
    }

    /** Fix GPS crudo. Con fusión ON aplica el fusionado y rezaga el ticker de túnel. */
    fun onGpsLocation(location: Location) {
        if (isFusionEnabled()) {
            val fused = adapter.fuse(location)
            recordFusionTransition()
            if (fused != null) {
                applyRealLocation(fused)
                scheduleNextTick(GAP_ACTIVATION_DELAY_MS)
            } else if (!tickArmed) {
                scheduleNextTick(GAP_ACTIVATION_DELAY_MS)
            }
        } else {
            resetFusionState()
            applyRealLocation(location)
        }
    }

    fun onGnssQualityChanged(quality: GnssFixQuality?) {
        adapter.updateGnssQuality(quality)
    }

    /** Permite predecir ante cortes de señal cuando haya movimiento (idempotente). */
    fun start() {
        started = true
        if (!isFusionEnabled()) {
            resetFusionState()
            return
        }
        if (!tickArmed) {
            scheduleNextTick(GAP_ACTIVATION_DELAY_MS)
        }
    }

    /** Detiene el ticker (onPause/onDestroy). */
    fun stop() {
        started = false
        resetFusionState()
    }

    private fun resetFusionState() {
        cancelTick()
        adapter.reset()
        transitionGate.reset()
    }

    private fun cancelTick() {
        if (!tickArmed) return
        ticker.removeCallbacks(tickRunnable)
        tickArmed = false
    }

    private fun scheduleNextTick(delayMs: Long) {
        cancelTick()
        if (started && isFusionEnabled() && (adapter.lastFix?.speedMps ?: 0f) > 0f) {
            tickArmed = true
            ticker.postDelayed(tickRunnable, delayMs)
        }
    }

    private fun recordFusionTransition() {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) {
            transitionGate.reset()
            return
        }
        val fix = adapter.lastFix ?: return
        if (!transitionGate.shouldReport(fix.state, elapsedRealtimeMs())) return
        CanBusDiagnosticLogger.log(
            "MAP_FUSION_STATE state=${fix.state} source=${fix.source}"
        )
    }

    private companion object {
        // Espera >1 s antes de activar dead-reckoning para no emitir ticks sintéticos con GPS normal a 1 Hz.
        const val GAP_ACTIVATION_DELAY_MS = 1_200L
        const val TUNNEL_TICK_MS = 500L
    }
}
