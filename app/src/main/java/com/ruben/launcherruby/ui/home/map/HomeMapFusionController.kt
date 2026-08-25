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
 *  - ticker P2 ([start]/[stop]): entre los fixes (≈1 Hz limpio en el chip AC8257, sin
 *    batching; ver docs/reverse_engineering/gps_findings.md) extrapola por dead-reckoning
 *    a ~10 Hz para rellenar el hueco de ~1 s. El ValueAnimator del marcador suaviza por
 *    debajo a tasa de pantalla, así que 10 Hz basta y deja CPU al render del mapa.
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
    private val ticker: FusionTickerScheduler = MainLooperFusionTickerScheduler()
) {
    private val adapter = LocationFusionAdapter(
        vehicleSpeedSample = vehicleSpeedSample,
        isReverse = isReverse
    )

    private val transitionGate = FusionStateTransitionGate()
    private val tickRunnable: Runnable = Runnable {
        if (!isFusionEnabled()) {
            adapter.reset()
            transitionGate.reset()
            return@Runnable
        }
        adapter.predict()?.let(applyPredictedLocation)
        recordFusionTransition()
        ticker.postDelayed(tickRunnable, TICK_MS)
    }

    /** Fix GPS crudo. Con fusión ON aplica el fusionado (o nada si se veta el primer fix). */
    fun onGpsLocation(location: Location) {
        if (isFusionEnabled()) {
            adapter.fuse(location)?.let(applyRealLocation)
            recordFusionTransition()
        } else {
            adapter.reset()
            transitionGate.reset()
            applyRealLocation(location)
        }
    }

    fun onGnssQualityChanged(quality: GnssFixQuality?) {
        adapter.updateGnssQuality(quality)
    }

    /** Arranca el ticker de predicción si la fusión está activa (idempotente). */
    fun start() {
        ticker.removeCallbacks(tickRunnable)
        if (isFusionEnabled()) ticker.postDelayed(tickRunnable, TICK_MS)
    }

    /** Detiene el ticker (onPause/onDestroy). */
    fun stop() = ticker.removeCallbacks(tickRunnable)

    private fun recordFusionTransition() {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) {
            transitionGate.reset()
            return
        }
        val fix = adapter.lastFix ?: return
        if (!transitionGate.shouldReport(fix.state, SystemClock.elapsedRealtime())) return
        CanBusDiagnosticLogger.log(
            "MAP_FUSION_STATE state=${fix.state} source=${fix.source}"
        )
    }

    private companion object {
        // ~10 Hz: por encima del umbral de fluidez para un marcador lento y por debajo
        // del coste que robaría CPU al render del mapa en el AC8257 (gps_findings.md).
        const val TICK_MS = 100L
    }
}
