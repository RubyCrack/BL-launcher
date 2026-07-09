package com.ruben.launcherruby.ui.home.telemetry

/**
 * Ordenador de viaje: distancia recorrida, velocidad media y tiempo transcurrido,
 * integrados localmente a partir de la velocidad efectiva (CAN/OBD) — sin PID nuevo.
 * Se reinicia manualmente (botón); no persiste entre sesiones.
 */
class TripComputer {
    private var lastTickMillis: Long = -1L
    private var lastSpeedKmh: Int = -1
    private var startMillis: Long = -1L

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
        startMillis = -1L
        distanceKm = 0.0
        elapsedMillis = 0L
    }

    /** Llamar en cada tick de telemetría con la velocidad efectiva (km/h, -1/negativa = desconocida). */
    fun update(speedKmh: Int, nowMillis: Long) {
        if (startMillis < 0) startMillis = nowMillis
        elapsedMillis = nowMillis - startMillis

        if (speedKmh >= 0) {
            if (lastTickMillis >= 0 && lastSpeedKmh >= 0) {
                val dtHours = (nowMillis - lastTickMillis) / 3_600_000.0
                val avgTickSpeed = (speedKmh + lastSpeedKmh) / 2.0
                distanceKm += avgTickSpeed * dtHours
            }
            lastTickMillis = nowMillis
            lastSpeedKmh = speedKmh
        } else {
            lastTickMillis = -1L
        }
    }
}
