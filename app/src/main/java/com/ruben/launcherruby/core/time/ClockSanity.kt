package com.ruben.launcherruby.core.time

import kotlin.math.abs

/**
 * Lógica pura de cordura del reloj de pared. Sin dependencias de Android para
 * poder cubrirla con tests JVM.
 *
 * CONTEXTO (log canbus_2026-07-10_00-07-26.txt): en el AC8257 el módulo GNSS
 * entrega la fecha de su firmware (2018-06-03) en el primer fix en frío, y el
 * HAL del fabricante la inyecta en el reloj del sistema. A partir de ese
 * instante todo certificado TLS es "not yet valid": el radar muere y GMS deja
 * de descargar teselas (el mapa se queda en blanco con el coche pintado
 * encima, porque el marcador se dibuja en local sin red).
 *
 * No podemos corregir el reloj — la app no está firmada con la plataforma, así
 * que SET_TIME es inalcanzable. Lo que sí podemos es *saber* que el reloj miente.
 */
object ClockSanity {

    /**
     * 2025-01-01T00:00:00Z. Cualquier reloj anterior a esto en un equipo que
     * ejecuta esta app es basura, no una hora real. Se compara con `<` para que
     * el propio suelo se considere plausible.
     */
    const val MIN_PLAUSIBLE_EPOCH_MS = 1_735_689_600_000L

    /** 2036-01-01T00:00:00Z. Reloj por encima indica RTC corrupto en el futuro (inclusivo). */
    const val MAX_PLAUSIBLE_EPOCH_MS = 2_082_758_400_000L

    /** Un salto real (2018) son millones de segundos; una corrección NTP, decenas. */
    const val DEFAULT_TOLERANCE_MS = 60_000L

    /** Par (reloj de pared, reloj monotónico) tomados en el mismo instante. */
    data class Baseline(val wallMs: Long, val elapsedMs: Long)

    fun isImplausible(wallMs: Long): Boolean =
        wallMs < MIN_PLAUSIBLE_EPOCH_MS || wallMs > MAX_PLAUSIBLE_EPOCH_MS

    /** Returns non-negative wall-clock age, or null if either clock is implausible or skewed future. */
    fun plausibleAgeMs(
        timestampWallMs: Long?,
        nowWallMs: Long,
        futureToleranceMs: Long = 0L
    ): Long? {
        if (timestampWallMs == null || isImplausible(timestampWallMs) || isImplausible(nowWallMs)) return null
        if (timestampWallMs > nowWallMs && timestampWallMs - nowWallMs > futureToleranceMs) return null
        return (nowWallMs - timestampWallMs).coerceAtLeast(0L)
    }

    /**
     * Cuánto se ha desviado el reloj de pared respecto a lo que predice el reloj
     * monotónico desde [baseline]. Negativo = el reloj ha retrocedido.
     */
    fun driftMs(baseline: Baseline, nowWallMs: Long, nowElapsedMs: Long): Long {
        require(nowElapsedMs >= baseline.elapsedMs) {
            "Monotonic clock went backwards: now=$nowElapsedMs < baseline=${baseline.elapsedMs}"
        }
        return nowWallMs - (baseline.wallMs + (nowElapsedMs - baseline.elapsedMs))
    }

    fun isJump(driftMs: Long, toleranceMs: Long = DEFAULT_TOLERANCE_MS): Boolean =
        abs(driftMs) > toleranceMs
}
