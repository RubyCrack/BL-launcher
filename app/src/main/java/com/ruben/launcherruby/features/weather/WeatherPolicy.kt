package com.ruben.launcherruby.features.weather

/**
 * Decisiones PURAS basadas en tiempo del clima (sin estado, sin IO): caducidad y throttle.
 *
 * Se extrae de [WeatherManager] para testearla en la JVM. La decisión de throttle y la de
 * "stale" tienen historial de bugs sutiles (el vaivén `||`/`&&` de marcarEstadoActualComoCacheSiViejo);
 * aislarlas como funciones puras permite fijar el comportamiento con tests en vez de con
 * comentarios. El now se pasa como parámetro (no se lee el reloj dentro) para que sea determinista.
 */
object WeatherPolicy {

    /** Un timestamp está caduco si no existe (<=0) o si supera [staleAfterMs] respecto a [now]. */
    fun isStale(now: Long, timestampMs: Long, staleAfterMs: Long): Boolean =
        timestampMs <= 0L || now - timestampMs > staleAfterMs

    /**
     * Decisión TEMPORAL de si se permite lanzar la petición (el CAS de "consulta en curso" queda
     * en el manager, es estado de concurrencia). Si [ignorarThrottle] es true, siempre permite.
     * Si no, permite solo cuando ha pasado al menos [throttleMs] desde la última actividad
     * (máximo entre la última consulta OK y el último intento).
     */
    fun puedePedir(
        now: Long,
        lastOkMs: Long,
        lastAttemptMs: Long,
        throttleMs: Long,
        ignorarThrottle: Boolean
    ): Boolean {
        if (ignorarThrottle) return true
        val ultimaActividad = maxOf(lastOkMs, lastAttemptMs)
        return now - ultimaActividad >= throttleMs
    }
}
