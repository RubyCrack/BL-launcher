package com.ruben.launcherruby.features.maps.location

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
 * P1: corrige posición en el callback GPS (veto + filtro complementario).
 * P2: `predict()` extrapola entre fixes (dead-reckoning) para alimentar el ticker.
 *
 * FUENTE DE VELOCIDAD (ver docs/reverse_engineering/gps_findings.md, Fase 0):
 * en esta head unit el CAN NO expone speed/steering ni con el coche en marcha
 * (rpm/speed/steer = centinela a 123 km/h en los logs de ruta). Por eso, cuando
 * `vehicleSpeedKmh()` es null, caemos a la velocidad del propio fix GPS — que sí
 * es válida en casi todas las muestras a 1 Hz limpio. El dead-reckoning rellena
 * así el hueco de ~1 s entre fixes; NO es una solución de túneles (sin GPS, la
 * velocidad GPS también se vuelve rancia → el motor congela vía maxDeadReckonMs).
 *
 * Threading: Main-only, igual que el motor.
 */
class LocationFusionAdapter(
    private val engine: LocationFusionEngine = LocationFusionEngine(),
    /** Velocidad CAN/OBD resuelta en km/h, o null si ambas fuentes están en timeout. */
    private val vehicleSpeedKmh: () -> Int?,
    /** True si el coche está en marcha atrás; el motor congela (HOLD) en vez de dead-reckon. */
    private val isReverse: () -> Boolean = { false }
) {
    // Plantilla de metadatos (provider/time/accuracy) del último fix real, para
    // construir los Location predichos entre fixes. Solo la posición se sobrescribe.
    private var lastRealLocation: Location? = null
    // Última velocidad GPS conocida (m/s), usada como fuente del dead-reckoning
    // cuando el CAN no la entrega.
    private var lastGpsSpeedMps: Float? = null

    /**
     * Pasa un fix GPS crudo por el motor y devuelve el Location fusionado.
     * Si el motor no puede producir fix, devuelve null para que el mapa no se
     * mueva con un primer fix de mala precisión cuando la fusión está activa.
     */
    fun fuse(location: Location): Location? {
        val nowMs = SystemClock.elapsedRealtime()

        val gpsSpeedMps = if (location.hasSpeed()) location.speed else null
        lastGpsSpeedMps = gpsSpeedMps
        val speedMps = resolveSpeedMps(gpsSpeedMps)
        engine.onVehicleSpeed(speedMps, valid = speedMps != null, nowMs = nowMs)

        val fix = engine.onGpsFix(
            lat = location.latitude,
            lng = location.longitude,
            accuracyM = if (location.hasAccuracy()) location.accuracy else NO_ACCURACY_M,
            bearingDeg = if (location.hasBearing()) location.bearing else null,
            hasBearing = location.hasBearing(),
            nowMs = nowMs
        ) ?: return null

        lastRealLocation = location
        // Copia del original (provider/time/accuracy/speed/bearing intactos);
        // solo la posición es fusionada. MapManager sigue siendo el sink sin cambios.
        return Location(location).apply {
            latitude = fix.lat
            longitude = fix.lng
        }
    }

    /**
     * Tick de dead-reckoning entre fixes (P2). Extrapola desde el estado del motor
     * con la última velocidad conocida (CAN si existe, si no GPS) a lo largo del
     * rumbo actual. Devuelve null si aún no hay estado (sin fix previo) o si el
     * motor decide HOLD efectivo sin metadatos sobre los que construir un Location.
     *
     * El Location devuelto copia los metadatos del último fix real (accuracy/time),
     * de modo que pasa el filtro de precisión de MapManager igual que un fix real.
     */
    fun predict(): Location? {
        val base = lastRealLocation ?: return null
        val nowMs = SystemClock.elapsedRealtime()

        val speedMps = resolveSpeedMps(lastGpsSpeedMps)
        val fix = engine.predict(
            inputSpeedMps = speedMps,
            // Sin steering por CAN en este hardware → el motor mantiene rumbo.
            steeringAngleDeg = null,
            steeringSampleAgeMs = Long.MAX_VALUE,
            // En marcha atrás el motor congela (HOLD); sin esto, dead-reckonaba hacia
            // delante con la velocidad GPS mientras el coche retrocede → estado corrupto.
            reverse = isReverse(),
            nowMs = nowMs
        ) ?: return null

        return Location(base).apply {
            latitude = fix.lat
            longitude = fix.lng
        }
    }

    fun reset() {
        engine.reset()
        lastRealLocation = null
        lastGpsSpeedMps = null
    }

    /**
     * CAN/OBD si entrega un valor estrictamente positivo; de lo contrario, velocidad GPS.
     * Un CAN que devuelve 0 km/h en este hardware (PSA C4) es sentinel, no "coche parado":
     * el perfil PSA nunca emite speed/rpm reales (ver vehicle_speed_rpm_findings.md).
     * Permitir que un 0 de CAN suplante al GPS mataría el dead-reckoning en marcha.
     * Si el coche está de verdad parado, el propio GPS también entrega 0 → mismo resultado.
     */
    private fun resolveSpeedMps(gpsSpeedMps: Float?): Float? {
        val kmh = vehicleSpeedKmh()
        return if (kmh != null && kmh > 0) kmh / 3.6f else gpsSpeedMps
    }

    private companion object {
        // Fix sin accuracy reportada → trátalo como poco fiable (techo de confianza).
        const val NO_ACCURACY_M = 50f
    }
}
