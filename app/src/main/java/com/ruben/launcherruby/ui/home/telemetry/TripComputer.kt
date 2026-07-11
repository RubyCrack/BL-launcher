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
        lastTickMillis = -1L
        lastSpeedKmh = -1
        distanceKm = 0.0
        elapsedMillis = 0L
    }

    /** Llamar en cada tick de telemetría con la velocidad efectiva (km/h, -1/negativa = desconocida). */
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
            lastTickMillis = -1L
        }
    }
}
