package com.ruben.launcherruby.ui.home.telemetry

/**
 * Ordenador de viaje: distancia recorrida, velocidad media y tiempo transcurrido,
 * integrados localmente a partir de la velocidad efectiva (CAN/OBD) — sin PID nuevo.
 * Se reinicia manualmente (botón); no persiste entre sesiones.
 */
class TripComputer {
    private var lastTickMillis: Long = -1L
    private var lastSpeedKmh: Int = -1

    var distanceKm: Double = 0.0
        private set
    var elapsedMillis: Long = 0L
        private set

    val avgSpeedKmh: Double
        get() {
            val hours = elapsedMillis / 3_600_000.0
            return if (hours <= 0.0) 0.0 else distanceKm / hours
        }

    fun reset() {
        pause()
        distanceKm = 0.0
        elapsedMillis = 0L
    }

    /** Corta el intervalo actual al salir de Home o perder la fuente de velocidad. */
    fun pause() {
        lastTickMillis = -1L
        lastSpeedKmh = -1
    }

    /** Pulso de 1 Hz independiente de los cambios de valor publicados por la telemetría. */
    fun tick(speedKmh: Int?, sampledAtMs: Long?, nowMillis: Long) {
        val freshSpeed = if (
            sampledAtMs != null && sampledAtMs in 1..nowMillis &&
            nowMillis - sampledAtMs <= MAX_SAMPLE_AGE_MS
        ) speedKmh else null
        update(freshSpeed ?: -1, nowMillis)
    }

    /** Integra un intervalo corto; velocidad negativa o desconocida corta el intervalo. */
    fun update(speedKmh: Int, nowMillis: Long) {
        if (speedKmh >= 0) {
            if (lastTickMillis >= 0 && lastSpeedKmh >= 0) {
                val dtMillis = nowMillis - lastTickMillis
                
                // Si la diferencia es menor a 5 segundos (ej. gap normal del bus CAN o OBD),
                // la sumamos al viaje. Si es mayor, significa que la app estuvo suspendida
                // o el coche durmiendo, por lo que ignoramos el "hueco" de tiempo muerto.
                if (dtMillis in 0..5000L) {
                    elapsedMillis += dtMillis
                    val dtHours = dtMillis / 3_600_000.0
                    val avgTickSpeed = (speedKmh + lastSpeedKmh) / 2.0
                    distanceKm += avgTickSpeed * dtHours
                }
            }
            lastTickMillis = nowMillis
            lastSpeedKmh = speedKmh
        } else {
            pause()
        }
    }

    private companion object {
        const val MAX_SAMPLE_AGE_MS = 5_000L
    }
}
