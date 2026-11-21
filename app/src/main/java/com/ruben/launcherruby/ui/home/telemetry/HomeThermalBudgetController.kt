package com.ruben.launcherruby.ui.home.telemetry

import android.os.SystemClock
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel

import com.ruben.launcherruby.core.safety.GpsSpeedSnapshot

/**
 * Presupuesto térmico y de movimiento de Home, extraído de HomeActivity (refactor
 * 2026-07-06, conservando comportamiento). Gobierna:
 *
 * - Transiciones de nivel térmico (texto de estado + presupuesto por nivel).
 * - Supresión de animaciones decorativas por velocidad (reduce-motion conduciendo),
 *   con fallback a velocidad GPS solo si el fix es reciente (TTL) para no mantener
 *   una reducción por una velocidad antigua.
 *
 * Las acciones sobre views/controllers se inyectan como lambdas (mismo patrón que
 * HomeMapFusionController): la Activity conserva el "qué tocar", este controller el
 * "cuándo y por qué". Estado expuesto ([level], [motionSuppressedBySpeed]) porque
 * glow/onda/fondo lo consultan en sus propias decisiones.
 */
class HomeThermalBudgetController(
    private val renderStatus: (texto: String, hot: Boolean, tempC: Int?, hasCpuTemperature: Boolean) -> Unit,
    private val aplicarNivelesTermicos: (ThermalLevel) -> Unit,
    private val calmarDecoraciones: () -> Unit,
    private val restaurarPreferenciaMovimiento: () -> Unit,
    private val refrescarDecoracionesMusica: () -> Unit,
    private val isReverseActive: () -> Boolean,
    private val reduceMotionWhileDriving: () -> Boolean,
    private val currentThermalLevel: () -> ThermalLevel = {
        LauncherEventBus.health.value.thermalLevel
    },
    private val currentGpsSpeed: () -> GpsSpeedSnapshot = {
        LauncherEventBus.health.value.let { GpsSpeedSnapshot(it.lastGpsFixAtMs, it.lastGpsSpeedKmh) }
    },
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime
) {

    var level: ThermalLevel = currentThermalLevel()
        private set

    var motionSuppressedBySpeed = false
        private set

    private var cacheUltimoTexto: String? = null
    private var cacheUltimaTemperatura: Int? = null
    private var lastHadCpuTemperature = false
    private var lastSpeedMotionSuppression: Boolean? = null
    private var appliedThermalLevel: ThermalLevel? = null

    fun onThermalUpdate(nuevoNivel: ThermalLevel, tempC: Int?, isCpuOrSoc: Boolean = true) {
        level = nuevoNivel
        val hasCpuTemperature = tempC != null && isCpuOrSoc
        val baseText = if (hasCpuTemperature) "CPU $tempC°C" else "TEMP N/A"
        val texto = when (nuevoNivel) {
            ThermalLevel.NORMAL -> baseText
            ThermalLevel.WARM -> "$baseText · 20 FPS"
            ThermalLevel.HOT -> "THERMAL OVERHEAT"
        }
        if (texto != cacheUltimoTexto || tempC != cacheUltimaTemperatura || hasCpuTemperature != lastHadCpuTemperature) {
            renderStatus(texto, nuevoNivel == ThermalLevel.HOT, tempC, hasCpuTemperature)
            cacheUltimoTexto = texto
            cacheUltimaTemperatura = tempC
            lastHadCpuTemperature = hasCpuTemperature
        }
        if (appliedThermalLevel != nuevoNivel) aplicarPresupuesto(nuevoNivel)
    }

    /** Reaplica el presupuesto con el nivel actual del bus (onResume de Home). */
    fun reaplicar() {
        level = currentThermalLevel()
        if (!reduceMotionWhileDriving()) {
            motionSuppressedBySpeed = false
            lastSpeedMotionSuppression = false
        }
        aplicarPresupuesto(level)
    }

    /** Re-renders the last cached thermal status onto a newly bound dashboard view. */
    fun reapplyStatus() {
        val texto = cacheUltimoTexto ?: return
        renderStatus(texto, level == ThermalLevel.HOT, cacheUltimaTemperatura, lastHadCpuTemperature)
    }

    /** Reaplica límites y calmado HOT sin habilitar movimiento decorativo. */
    fun reaplicarSinMovimiento() {
        level = currentThermalLevel()
        aplicarPresupuesto(level, restoreMotion = false)
    }

    fun onSpeedChanged(telemetrySpeedKmh: Int?) {
        // Cero telemétrico es una muestra válida de vehículo detenido. Solo se consulta GPS
        // cuando la fuente CAN/OBD está ausente; si tampoco hay fix reciente, se conserva la
        // decisión anterior para no reactivar decoraciones tras una pérdida de señal.
        val speedForHmi = if (!reduceMotionWhileDriving()) 0 else telemetrySpeedKmh?.takeIf { it >= 0 } ?: run {
            val gps = currentGpsSpeed()
            val gpsFresca = gps.lastFixAtMs > 0L &&
                elapsedRealtimeMs() - gps.lastFixAtMs in 0 until GPS_SPEED_TTL_MS
            gps.speedKmh.takeIf { gpsFresca && it >= 0 }
        }
        if (speedForHmi == null) return

        motionSuppressedBySpeed =
            reduceMotionWhileDriving() && speedForHmi > REDUCE_MOTION_SPEED_THRESHOLD_KMH
        // RPM, doors and sample timestamps also emit telemetry. Reapply motion only
        // when its speed decision changes; explicit thermal/resume reapply stays independent.
        if (motionSuppressedBySpeed == lastSpeedMotionSuppression) return
        lastSpeedMotionSuppression = motionSuppressedBySpeed
        if (motionSuppressedBySpeed || level == ThermalLevel.HOT || isReverseActive()) {
            calmarDecoraciones()
        } else {
            restaurarPreferenciaMovimiento()
        }
    }

    private fun aplicarPresupuesto(
        nivel: ThermalLevel,
        restoreMotion: Boolean = true
    ) {
        aplicarNivelesTermicos(nivel)
        appliedThermalLevel = nivel

        if (nivel == ThermalLevel.HOT) {
            calmarDecoraciones()
            return
        }

        if (restoreMotion && !isReverseActive() && !motionSuppressedBySpeed) {
            restaurarPreferenciaMovimiento()
            refrescarDecoracionesMusica()
        }
    }

    private companion object {
        private const val REDUCE_MOTION_SPEED_THRESHOLD_KMH = 30
        private const val GPS_SPEED_TTL_MS = 5_000L
    }
}
