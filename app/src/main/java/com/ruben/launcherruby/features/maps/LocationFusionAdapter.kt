package com.ruben.launcherruby.features.maps

import android.location.Location
import android.os.SystemClock

/**
 * Adapter Android fino sobre LocationFusionEngine (núcleo puro, ver claude_proposal.md §4.4).
 *
 * Responsabilidades — y nada más:
 *  - Convertir Location ↔ primitivas (el motor no conoce Android, G4).
 *  - Estampar cada `nowMs` con SystemClock.elapsedRealtime() (contrato monotónico, review-1).
 *  - Inyectar la velocidad real del vehículo (CAN/OBD resuelta) en cada fix.
 *  - Construir el Location de salida copiando provider/time/accuracy del original.
 *
 * P1: solo corrige posición en el callback GPS (veto + filtro complementario).
 * El ticker 4 Hz de dead-reckoning (P2) y el rumbo por volante (P2-G6) se añaden después.
 *
 * Threading: Main-only, igual que el motor.
 */
class LocationFusionAdapter(
    private val engine: LocationFusionEngine = LocationFusionEngine(),
    /** Velocidad CAN/OBD resuelta en km/h, o null si ambas fuentes están en timeout. */
    private val vehicleSpeedKmh: () -> Int?
) {

    /**
     * Pasa un fix GPS crudo por el motor y devuelve el Location fusionado.
     * Si el motor no puede producir fix, devuelve null para que el mapa no se
     * mueva con un primer fix de mala precisión cuando la fusión está activa.
     */
    fun fuse(location: Location): Location? {
        val nowMs = SystemClock.elapsedRealtime()

        val kmh = vehicleSpeedKmh()
        engine.onVehicleSpeed(kmh?.let { it / 3.6f }, valid = kmh != null, nowMs = nowMs)

        val fix = engine.onGpsFix(
            lat = location.latitude,
            lng = location.longitude,
            accuracyM = if (location.hasAccuracy()) location.accuracy else NO_ACCURACY_M,
            bearingDeg = if (location.hasBearing()) location.bearing else null,
            hasBearing = location.hasBearing(),
            nowMs = nowMs
        ) ?: return null

        // Copia del original (provider/time/accuracy/speed/bearing intactos);
        // solo la posición es fusionada. MapManager sigue siendo el sink sin cambios.
        return Location(location).apply {
            latitude = fix.lat
            longitude = fix.lng
        }
    }

    fun reset() = engine.reset()

    private companion object {
        // Fix sin accuracy reportada → trátalo como poco fiable (techo de confianza).
        const val NO_ACCURACY_M = 50f
    }
}
