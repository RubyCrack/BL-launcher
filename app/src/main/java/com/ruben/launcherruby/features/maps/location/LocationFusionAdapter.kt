package com.ruben.launcherruby.features.maps.location

import android.location.Location
import android.location.LocationManager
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
 * FUENTE DE VELOCIDAD:
 * en esta head unit el CAN NO expone speed/steering ni con el coche en marcha
 * (rpm/speed/steer = centinela a 123 km/h en los logs de ruta). Por eso, cuando
 * la muestra CAN/OBD es null o caduca, caemos a la velocidad del propio fix GPS — que sí
 * es válida en casi todas las muestras a 1 Hz limpio. El dead-reckoning rellena
 * así el hueco de ~1 s entre fixes; NO es una solución de túneles (sin GPS, la
 * velocidad GPS también se vuelve rancia → el motor congela vía maxDeadReckonMs).
 *
 * Threading: Main-only, igual que el motor.
 */
class LocationFusionAdapter(
    private val engine: LocationFusionEngine = LocationFusionEngine(),
    /** Velocidad CAN/OBD resuelta con el timestamp real de su última muestra. */
    private val vehicleSpeedSample: () -> SpeedSample?,
    /** True si el coche está en marcha atrás; el motor congela (HOLD) en vez de dead-reckon. */
    private val isReverse: () -> Boolean = { false },
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime
) {
    // Plantilla de metadatos (provider/time/accuracy) del último fix real, para
    // construir las predicciones sin renovar la antigüedad de la muestra GPS.
    private var lastRealLocation: Location? = null
    // Última velocidad GPS conocida (m/s), usada como fuente del dead-reckoning
    // cuando el CAN no la entrega.
    private var lastGpsSpeed: SpeedSample? = null
    private var gnssQuality: GnssFixQuality? = null
    // Reused lazily across 10 Hz Main-only predict() ticks; kept null on construction/reset for pure-JVM tests.
    private var predictedLocation: Location? = null

    var lastFix: LocationFusionEngine.Fix? = null
        private set

    /**
     * Pasa un fix GPS crudo por el motor y devuelve el Location fusionado.
     * Si el motor no puede producir fix, devuelve null para que el mapa no se
     * mueva con un primer fix de mala precisión cuando la fusión está activa.
     */
    fun fuse(location: Location): Location? {
        val nowMs = elapsedRealtimeMs()
        val gpsSampledAtMs = LocationFusionSpeedResolver.gpsSampledAtMs(
            location.elapsedRealtimeNanos,
            nowMs
        )

        val incomingSpeed = if (location.hasSpeed() && gpsSampledAtMs > 0L &&
            location.speed.isFinite() && location.speed >= 0f) {
            SpeedSample(location.speed, SpeedSource.GPS, gpsSampledAtMs)
        } else null
        val speedSample = LocationFusionSpeedResolver.resolve(vehicleSpeedSample(), incomingSpeed ?: lastGpsSpeed, nowMs)
        engine.onVehicleSpeed(
            speedSample?.speedMps,
            valid = speedSample != null
        )

        // Only GPS_PROVIDER fixes reflect GNSS satellite quality; allow NETWORK_PROVIDER fallback through.
        val effectiveQuality = if (location.provider == LocationManager.GPS_PROVIDER) gnssQuality else null
        val accuracyM = if (location.hasAccuracy()) location.accuracy else NO_ACCURACY_M
        val fix = engine.onGpsFix(
            lat = location.latitude,
            lng = location.longitude,
            accuracyM = accuracyM,
            bearingDeg = if (location.hasBearing()) location.bearing else null,
            hasBearing = location.hasBearing(),
            nowMs = nowMs,
            quality = effectiveQuality,
            sampledAtMs = gpsSampledAtMs
        ) ?: return null

        val degradedSignal = effectiveQuality == GnssFixQuality.SEARCHING ||
            (accuracyM.isFinite() && accuracyM > engine.accuracyTrustCeilM)
        if (fix.source == LocationFusionEngine.Source.HOLD) {
            // Keep prior moving lastFix on degraded GPS/SEARCHING fixes so 10 Hz dead-reckoning
            // continues until predict() itself reaches HOLD or the 12 s timeout.
            if (!degradedSignal || lastFix == null || lastFix?.source == LocationFusionEngine.Source.HOLD) {
                lastFix = fix
            }
            return null
        }

        lastFix = fix
        if (incomingSpeed != null) lastGpsSpeed = incomingSpeed
        val base = Location(location).apply { extras = null }
        lastRealLocation = base
        return Location(base).apply {
            latitude = fix.lat
            longitude = fix.lng
            if (location.hasBearing()) bearing = fix.headingDeg
            speed = fix.speedMps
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
        val nowMs = elapsedRealtimeMs()

        val speedSample = resolveSpeedSample(nowMs)
        val fix = engine.predict(
            speedSample = speedSample,
            // Sin steering por CAN en este hardware → el motor mantiene rumbo.
            steeringAngleDeg = null,
            steeringSampleAgeMs = Long.MAX_VALUE,
            // En marcha atrás el motor congela (HOLD); sin esto, dead-reckonaba hacia
            // delante con la velocidad GPS mientras el coche retrocede → estado corrupto.
            reverse = isReverse(),
            nowMs = nowMs
        ) ?: return null
        lastFix = fix

        if (fix.source == LocationFusionEngine.Source.HOLD) return null

        val out = predictedLocation ?: Location("fusion").also { predictedLocation = it }
        out.reset()
        out.provider = base.provider
        out.latitude = fix.lat
        out.longitude = fix.lng
        if (base.hasAccuracy()) {
            out.accuracy = base.accuracy
        }
        out.time = base.time
        out.elapsedRealtimeNanos = base.elapsedRealtimeNanos
        out.bearing = fix.headingDeg
        out.speed = fix.speedMps
        return out
    }

    fun reset() {
        engine.reset()
        lastRealLocation = null
        lastGpsSpeed = null
        lastFix = null
        predictedLocation = null
    }

    fun updateGnssQuality(quality: GnssFixQuality?) {
        gnssQuality = quality
    }

    private fun resolveSpeedSample(nowMs: Long): SpeedSample? =
        LocationFusionSpeedResolver.resolve(vehicleSpeedSample(), lastGpsSpeed, nowMs)

    private companion object {
        // Fix sin accuracy reportada → trátalo como poco fiable (techo de confianza).
        const val NO_ACCURACY_M = 50f
    }
}
