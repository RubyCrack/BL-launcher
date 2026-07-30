package com.ruben.launcherruby.features.maps.location

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class SpeedSource { CAN, GPS }

data class SpeedSample(
    val speedMps: Float,
    val source: SpeedSource,
    val sampledAtMs: Long
)

enum class FusionState { GPS_RELIABLE, GPS_WEAK, PREDICTING, NO_POSITION }

/**
 * Motor de fusión de posición asistido por CANbus (ver claude_proposal.md).
 *
 * Combina GPS crudo + velocidad real del vehículo (CAN/OBD) + ángulo de volante (G6)
 * para: vetar fixes imposibles (C), dead-reckoning entre fixes y en túneles (A),
 * y corregir con filtro complementario en cada fix bueno (B).
 *
 * NÚCLEO PURO: sin Context, sin android.location.Location — solo primitivas,
 * para que corra bajo tests JVM planos (G4). El adapter Android vive aparte.
 *
 * CONTRATO DE RELOJ (review-1): cada `nowMs` DEBE ser un reloj monotónico —
 * SystemClock.elapsedRealtime(). NUNCA System.currentTimeMillis(): un salto de
 * sincronización NTP/MCU se convertiría en un salto sintético gigante de
 * dead-reckoning. El motor asume dt = now - lastNow como tiempo real de movimiento.
 *
 * THREADING: single-thread por contrato — se llama solo desde Main (callback GPS
 * y ticker 4 Hz). Sin locks, igual que los demás helpers extraídos.
 */
class LocationFusionEngine(private val cfg: Config = Config()) {

    data class Config(
        val maxDeadReckonMs: Long = 12_000L,   // G5: deja de predecir tras esto sin GPS
        val vetoSpeedMarginMps: Float = 8f,    // C: margen sobre la velocidad CAN para un salto plausible
        val accuracyTrustFloorM: Float = 5f,   // mejor accuracy GPS → máxima mezcla hacia GPS
        val accuracyTrustCeilM: Float = 50f,   // peor accuracy aceptada → mínima mezcla
        val wheelbaseM: Float = 2.61f,         // G6: batalla del C4 II, para el yaw del modelo bicicleta
        val steeringToRoadWheelRatio: Float = 200f / 38f, // G6: IVICar MAX_STEERING/MAX_WHEEL (≈5.26) — se ajusta por calibración (Q6)
        val steeringMaxAgeMs: Long = 700L,     // G6/review-3: ignora steering más viejo que esto (jitter CAN); congela rumbo
        val maxLateralAccelG: Float = 0.4f,    // G6/review-3: clamp físico de yaw-rate (un volantazo stale no gira el punto)
        val canSpeedMaxAgeMs: Long = 1_500L,
        val gpsSpeedMaxAgeMs: Long = 2_000L,
        // Curva GPS-only (PROPUESTA_CODEX §1): sin steering CAN, deriva el giro del propio
        // historial de bearing GPS para predecir un arco en vez de prolongar la tangente.
        val gpsYawEmaAlpha: Float = 0.4f,      // suavizado del yaw-rate derivado del bearing GPS
        val gpsYawRetainPerS: Float = 0.5f     // retención por segundo del yaw GPS en dead-reckoning (fade a recta)
    )

    // Resultado: posición fusionada lista para proyectar a Location.
    data class Fix(
        val lat: Double, val lng: Double,
        val headingDeg: Float, val speedMps: Float,
        val timestampMs: Long, val source: Source,
        val state: FusionState
    )

    enum class Source { GPS_CORRECTED, DEAD_RECKONED, GPS_RAW, HOLD }

    // ── Estado interno ───────────────────────────────────────────────────────
    private var hasState = false
    private var lat = 0.0
    private var lng = 0.0
    private var headingDeg = 0f
    private var lastNowMs = 0L           // monotónico, último evento procesado
    private var lastReliableGpsMs = 0L   // monotónico, último fix fiable (acota la ventana G5)
    private var lastGpsSampleAtMs = 0L   // timestamp real del último fix GPS procesado

    // Velocidad de vehículo más reciente (m/s); null = sin fuente válida.
    private var vehicleSpeedMps: Float? = null

    // Curva GPS-only: yaw-rate (°/s) estimado del cambio de bearing entre fixes, el último
    // bearing y SU PROPIO timestamp. lastBearingAtMs es independiente de lastNowMs: este último
    // lo pisan los ticks de predict() (~100 ms), así que dividir Δbearing por él inflaría el giro
    // hasta ~10× (Δbearing es entre fixes GPS, ~1 s). Requieren ≥2 fixes con bearing → 0 con uno.
    private var gpsYawRateDegPerS = 0f
    private var lastBearingDeg: Float? = null
    private var lastBearingAtMs = 0L

    /** Notifica velocidad de vehículo más reciente (CAN/OBD resuelta), m/s. */
    fun onVehicleSpeed(speedMps: Float?, valid: Boolean, nowMs: Long) {
        vehicleSpeedMps = if (valid && speedMps != null && speedMps >= 0f) speedMps else null
    }

    /**
     * Llega un fix GPS crudo. Devuelve la posición fusionada/corregida
     * (o null si se veta y no hay estado previo).
     */
    fun onGpsFix(
        lat: Double, lng: Double, accuracyM: Float, bearingDeg: Float?,
        hasBearing: Boolean, nowMs: Long, quality: GnssFixQuality? = null,
        sampledAtMs: Long = nowMs
    ): Fix? {
        val dtS = deltaSeconds(nowMs)
        lastNowMs = nowMs

        val canSpeed = vehicleSpeedMps // velocidad CAN: mejor estimación real de movimiento
        val gpsState = if (quality == null || quality == GnssFixQuality.LOCKED) {
            FusionState.GPS_RELIABLE
        } else {
            FusionState.GPS_WEAK
        }

        if (!hasState) {
            if (sampledAtMs !in 1..nowMs) return null
            // AUDIT Codex mapas #2: no anclar el dead-reckoning a un primer fix de
            // mala precisión. accuracyTrustCeilM es la peor accuracy que alguna vez
            // mezclaríamos; por encima de eso no merece ser el origen del estado.
            // Devolvemos null (sin estado) → el adapter cae al Location original y
            // MapManager mantiene la ubicación configurada hasta un fix decente.
            if (accuracyM > cfg.accuracyTrustCeilM) return null
            // Primer fix: se acepta tal cual (no hay predicción contra la que comparar).
            this.lat = lat
            this.lng = lng
            if (hasBearing && bearingDeg != null) {
                headingDeg = wrap360(bearingDeg)
                lastBearingDeg = headingDeg
                lastBearingAtMs = nowMs
            }
            hasState = true
            lastGpsSampleAtMs = sampledAtMs
            updateLastReliableGps(gpsState, sampledAtMs, nowMs)
            return Fix(
                this.lat,
                this.lng,
                headingDeg,
                canSpeed ?: 0f,
                nowMs,
                Source.GPS_RAW,
                gpsState
            )
        }

        if (sampledAtMs !in 1..nowMs || sampledAtMs <= lastGpsSampleAtMs) {
            return Fix(
                this.lat,
                this.lng,
                headingDeg,
                0f,
                nowMs,
                Source.HOLD,
                FusionState.NO_POSITION
            )
        }
        lastGpsSampleAtMs = sampledAtMs

        if (accuracyM > cfg.accuracyTrustCeilM) {
            return Fix(
                this.lat,
                this.lng,
                headingDeg,
                0f,
                nowMs,
                Source.HOLD,
                FusionState.NO_POSITION
            )
        }

        // ── Veto C: ¿salto físicamente imposible vs velocidad CAN? ──────────
        val jumpM = distanceM(this.lat, this.lng, lat, lng)
        var trust = 1f
        val speedForVeto = vehicleSpeedMps
        if (speedForVeto != null && dtS > 0.0) {
            val plausibleM = (speedForVeto * dtS * 1.5) + accuracyM + cfg.vetoSpeedMarginMps * dtS
            if (jumpM > plausibleM) {
                // Down-weight duro, no drop: un vehículo realmente reubicado
                // re-engancha tras unos pocos fixes.
                trust = (plausibleM / jumpM).toFloat().coerceIn(0.05f, 0.3f)
            }
        }

        // ── Filtro complementario B: mezcla según accuracy (y veto) ─────────
        val span = (cfg.accuracyTrustCeilM - cfg.accuracyTrustFloorM)
        val t = ((accuracyM - cfg.accuracyTrustFloorM) / span).coerceIn(0f, 1f)
        val confidenceCap = when (quality) {
            GnssFixQuality.LOCKED, null -> 0.9f
            GnssFixQuality.WEAK -> 0.25f
            GnssFixQuality.SEARCHING -> 0.1f
        }
        val alpha = (lerp(0.9f, 0.1f, t) * trust)
            .coerceIn(0.01f, confidenceCap)

        this.lat += alpha * (lat - this.lat)
        this.lng += alpha * (lng - this.lng)

        // Rumbo: el bearing GPS es verdad absoluta cuando el coche se mueve
        // (mismo umbral 0.5 m/s que MapManager).
        val moving = (canSpeed ?: 0f) > 0.5f || jumpM / max(dtS, 0.001) > 0.5
        updateHeadingAndYawFromGps(hasBearing, bearingDeg, moving, nowMs)

        updateLastReliableGps(gpsState, sampledAtMs, nowMs)
        return Fix(
            this.lat,
            this.lng,
            headingDeg,
            canSpeed ?: 0f,
            nowMs,
            Source.GPS_CORRECTED,
            gpsState
        )
    }

    /**
     * Tick sin GPS: avanza por dead reckoning. Usa la velocidad del vehículo y,
     * si steeringAngleDeg != null Y steeringSampleAgeMs <= cfg.steeringMaxAgeMs,
     * integra el giro (modelo bicicleta, con yaw-rate clamped); si es null o está
     * stale, mantiene el último rumbo.
     * reverse == true ⇒ política HOLD (congela), nunca dead-reckon (review-2).
     */
    fun predict(
        inputSpeedMps: Float?, steeringAngleDeg: Float?, steeringSampleAgeMs: Long,
        reverse: Boolean, nowMs: Long
    ): Fix? = predict(
        speedSample = inputSpeedMps?.let { SpeedSample(it, SpeedSource.CAN, nowMs) },
        steeringAngleDeg = steeringAngleDeg,
        steeringSampleAgeMs = steeringSampleAgeMs,
        reverse = reverse,
        nowMs = nowMs
    )

    fun predict(
        speedSample: SpeedSample?, steeringAngleDeg: Float?, steeringSampleAgeMs: Long,
        reverse: Boolean, nowMs: Long
    ): Fix? {
        if (!hasState) return null

        val dtS = deltaSeconds(nowMs)
        lastNowMs = nowMs
        if (dtS <= 0.0) {
            // Salto de reloj hacia atrás o tick duplicado → cero movimiento sintético (T10).
            return Fix(lat, lng, headingDeg, 0f, nowMs, Source.HOLD, FusionState.NO_POSITION)
        }

        // Marcha atrás ⇒ HOLD estricto (review-2): congelar es más seguro que interpolar mal.
        if (reverse) {
            return Fix(lat, lng, headingDeg, 0f, nowMs, Source.HOLD, FusionState.NO_POSITION)
        }

        // Ventana acotada G5: sin GPS demasiado tiempo → HOLD, sin punto fugitivo.
        if (lastReliableGpsMs == 0L || nowMs - lastReliableGpsMs > cfg.maxDeadReckonMs) {
            return Fix(lat, lng, headingDeg, 0f, nowMs, Source.HOLD, FusionState.NO_POSITION)
        }

        val speed = speedSample?.takeIf { isSpeedSampleFresh(it, nowMs) }?.speedMps
        if (speed == null || speed <= 0f) {
            // Sin velocidad válida (o parado) → posición congelada, sin deriva (T7).
            return Fix(lat, lng, headingDeg, 0f, nowMs, Source.HOLD, FusionState.NO_POSITION)
        }

        // ── G6: rumbo desde el volante (modelo bicicleta), endurecido review-3 ──
        if (steeringAngleDeg != null && steeringSampleAgeMs <= cfg.steeringMaxAgeMs) {
            val roadWheelAngle = steeringAngleDeg / cfg.steeringToRoadWheelRatio
            var yawRate = (speed / cfg.wheelbaseM) * tan(Math.toRadians(roadWheelAngle.toDouble()))
            // Clamp físico: un coche no puede girar más rápido de lo que permite el agarre.
            val yawRateMax = (cfg.maxLateralAccelG * 9.81) / max(speed.toDouble(), 1.0)
            yawRate = yawRate.coerceIn(-yawRateMax, yawRateMax)
            headingDeg = wrap360(headingDeg + Math.toDegrees(yawRate * dtS).toFloat())
        } else if (gpsYawRateDegPerS != 0f) {
            // Sin steering CAN (caso de esta head unit): si los fixes GPS recientes describían
            // un giro, curva el rumbo siguiendo ese arco en vez de prolongar la tangente
            // (overshoot en curva, PROPUESTA_CODEX §1). Mismo clamp físico de yaw-rate, y el
            // giro decae hacia recta para no espiralar si el GPS deja de llegar.
            val yawRateMaxDeg = Math.toDegrees((cfg.maxLateralAccelG * 9.81) / max(speed.toDouble(), 1.0))
            val yawDeg = gpsYawRateDegPerS.toDouble().coerceIn(-yawRateMaxDeg, yawRateMaxDeg)
            headingDeg = wrap360(headingDeg + (yawDeg * dtS).toFloat())
            gpsYawRateDegPerS *= Math.pow(cfg.gpsYawRetainPerS.toDouble(), dtS).toFloat()
        }
        // steering null/stale y sin giro GPS ⇒ se mantiene el último rumbo (T9/T11).

        // ── Dead reckoning A ─────────────────────────────────────────────────
        val d = speed * dtS
        val headingRad = Math.toRadians(headingDeg.toDouble())
        val dNorth = d * cos(headingRad)
        val dEast = d * sin(headingRad)
        lat += dNorth / R_LAT_M_PER_DEG
        lng += dEast / (R_LAT_M_PER_DEG * cos(Math.toRadians(lat)))

        return Fix(
            lat,
            lng,
            headingDeg,
            speed,
            nowMs,
            Source.DEAD_RECKONED,
            FusionState.PREDICTING
        )
    }

    private fun isSpeedSampleFresh(sample: SpeedSample, nowMs: Long): Boolean {
        if (sample.speedMps < 0f) return false
        val ageMs = nowMs - sample.sampledAtMs
        if (ageMs < 0L) return false
        val maxAgeMs = when (sample.source) {
            SpeedSource.CAN -> cfg.canSpeedMaxAgeMs
            SpeedSource.GPS -> cfg.gpsSpeedMaxAgeMs
        }
        return ageMs <= maxAgeMs
    }

    private fun updateLastReliableGps(
        state: FusionState,
        sampledAtMs: Long,
        nowMs: Long
    ) {
        if (state != FusionState.GPS_RELIABLE) return
        if (sampledAtMs !in 1..nowMs) return
        lastReliableGpsMs = max(lastReliableGpsMs, sampledAtMs)
    }

    /**
     * Actualiza rumbo y yaw-rate GPS desde un fix. El yaw se divide por el intervalo ENTRE FIXES
     * con bearing (lastBearingAtMs), no por dtS (tiempo desde el último evento, incl. ticks de
     * predict ~100 ms, que inflaría el giro ~10×). Extraído de onGpsFix para acotar su complejidad.
     */
    private fun updateHeadingAndYawFromGps(
        hasBearing: Boolean, bearingDeg: Float?, moving: Boolean, nowMs: Long
    ) {
        if (hasBearing && bearingDeg != null && moving) {
            val newBearing = wrap360(bearingDeg)
            val prev = lastBearingDeg
            val bearingDtS = (nowMs - lastBearingAtMs) / 1000.0
            if (prev != null && bearingDtS > 0.0) {
                val rawYaw = (wrap180(newBearing - prev) / bearingDtS).toFloat()
                gpsYawRateDegPerS += cfg.gpsYawEmaAlpha * (rawYaw - gpsYawRateDegPerS)
            }
            headingDeg = newBearing
            lastBearingDeg = newBearing
            lastBearingAtMs = nowMs
        } else if (!moving) {
            // Parado: el bearing GPS no es fiable; relaja el giro estimado para no arrastrarlo.
            gpsYawRateDegPerS *= 0.5f
        }
    }

    fun reset() {
        hasState = false
        lat = 0.0
        lng = 0.0
        headingDeg = 0f
        lastNowMs = 0L
        lastReliableGpsMs = 0L
        lastGpsSampleAtMs = 0L
        vehicleSpeedMps = null
        gpsYawRateDegPerS = 0f
        lastBearingDeg = null
        lastBearingAtMs = 0L
    }

    // ── Helpers puros ────────────────────────────────────────────────────────

    /** dt en segundos; 0 si es el primer evento o si el reloj saltó hacia atrás (T10). */
    private fun deltaSeconds(nowMs: Long): Double {
        if (lastNowMs == 0L) return 0.0
        val dt = (nowMs - lastNowMs) / 1000.0
        return if (dt > 0.0) dt else 0.0
    }

    companion object {
        private const val R_LAT_M_PER_DEG = 111_320.0

        /** Distancia equirectangular en metros — sobra precisión a escala urbana. */
        internal fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val dLat = (lat2 - lat1) * R_LAT_M_PER_DEG
            val dLng = (lng2 - lng1) * R_LAT_M_PER_DEG * cos(Math.toRadians((lat1 + lat2) / 2.0))
            return sqrt(dLat * dLat + dLng * dLng)
        }

        internal fun wrap360(deg: Float): Float {
            var d = deg % 360f
            if (d < 0f) d += 360f
            return d
        }

        /** Normaliza una diferencia angular a (-180, 180] — para el delta de bearing entre fixes. */
        internal fun wrap180(deg: Float): Float {
            var d = deg % 360f
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            return d
        }

        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }
}
