package com.ruben.launcherruby.features.maps.location

import com.ruben.launcherruby.features.maps.location.LocationFusionEngine.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Tests T1–T12 de claude_proposal.md §6 — primer banco de tests JVM del proyecto.
 * El motor es puro (sin Android), así que corren sin Robolectric.
 */
class LocationFusionEngineTest {

    private val baseLat = 40.0
    private val baseLng = -3.7

    /** Motor con estado inicial: primer fix GPS en (baseLat, baseLng), rumbo Norte. */
    private fun engineWithFirstFix(
        cfg: LocationFusionEngine.Config = LocationFusionEngine.Config(),
        nowMs: Long = 1_000L,
        bearing: Float? = 0f
    ): LocationFusionEngine {
        val e = LocationFusionEngine(cfg)
        e.onVehicleSpeed(13.89f, valid = true) // ~50 km/h, "moving"
        val fix = e.onGpsFix(baseLat, baseLng, 5f, bearing, bearing != null, nowMs)
        assertNotNull(fix)
        assertEquals(Source.GPS_RAW, fix!!.source)
        return e
    }

    // T1. Dead reckoning recto: 50 km/h al Norte durante 2 s → delta lat esperado.
    @Test
    fun t1_straightLineDeadReckoning() {
        val e = engineWithFirstFix()
        val speed = 13.89f // 50 km/h
        val fix = e.predict(SpeedSample(speed, SpeedSource.CAN, sampledAtMs = 3_000L), null, 0L, reverse = false, nowMs = 3_000L)!!
        assertEquals(Source.DEAD_RECKONED, fix.source)
        val expectedDLat = (speed * 2.0) / 111_320.0 // hacia el Norte: todo a lat
        assertEquals(baseLat + expectedDLat, fix.lat, 1e-6)
        assertEquals(baseLng, fix.lng, 1e-7) // sin movimiento Este
    }

    // T2. Veto: salto de 300 m mientras CAN dice 40 km/h se atenúa fuerte; el punto no teleporta.
    @Test
    fun t2_impossibleJumpIsVetoed() {
        val e = engineWithFirstFix()
        e.onVehicleSpeed(11.1f, valid = true) // 40 km/h
        // 300 m al Norte ≈ 0.002695° lat, 1 s después. Plausible ≈ 11.1*1.5 + 5 + 8 ≈ 30 m.
        val jumpLat = baseLat + 300.0 / 111_320.0
        val fix = e.onGpsFix(jumpLat, baseLng, 5f, null, false, 2_000L)!!
        val movedM = LocationFusionEngine.distanceM(baseLat, baseLng, fix.lat, fix.lng)
        assertTrue("vetoed fix moved $movedM m; should be far less than 300", movedM < 100.0)
    }

    // T3. Mezcla complementaria: un fix de mala accuracy (45 m) mueve menos que uno bueno (5 m).
    @Test
    fun t3_complementaryBlendByAccuracy() {
        val targetLat = baseLat + 20.0 / 111_320.0 // 20 m al Norte, plausible

        val good = engineWithFirstFix()
        val goodFix = good.onGpsFix(targetLat, baseLng, 5f, null, false, 2_000L)!!
        val goodMove = LocationFusionEngine.distanceM(baseLat, baseLng, goodFix.lat, goodFix.lng)

        val poor = engineWithFirstFix()
        val poorFix = poor.onGpsFix(targetLat, baseLng, 45f, null, false, 2_000L)!!
        val poorMove = LocationFusionEngine.distanceM(baseLat, baseLng, poorFix.lat, poorFix.lng)

        assertTrue("good=$goodMove poor=$poorMove", goodMove > poorMove)
    }

    // T4. Hueco y re-enganche: GPS en silencio 8 s con CAN válido → DEAD_RECKONED; buen fix → GPS_CORRECTED.
    @Test
    fun t4_gapThenRelock() {
        val e = engineWithFirstFix()
        var now = 1_000L
        var last: LocationFusionEngine.Fix? = null
        repeat(32) { // 8 s a 4 Hz
            now += 250L
            last = e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = now), null, 0L, reverse = false, nowMs = now)
        }
        assertEquals(Source.DEAD_RECKONED, last!!.source)
        val relock = e.onGpsFix(last!!.lat, last!!.lng, 5f, 0f, true, now + 250L)!!
        assertEquals(Source.GPS_CORRECTED, relock.source)
    }

    // T5. Ventana acotada: GPS en silencio > maxDeadReckonMs → HOLD (sin punto fugitivo).
    @Test
    fun t5_boundedWindowHold() {
        val e = engineWithFirstFix()
        val fix = e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 1_000L + 12_001L), null, 0L, reverse = false, nowMs = 1_000L + 12_001L)!!
        assertEquals(Source.HOLD, fix.source)
        assertEquals(baseLat, fix.lat, 1e-9)
        assertEquals(baseLng, fix.lng, 1e-9)
    }

    // T6. Marcha atrás: reverseActive → HOLD (posición congelada, sin dead-reckon).
    @Test
    fun t6_reverseIsHold() {
        val e = engineWithFirstFix()
        val fix = e.predict(SpeedSample(5f, SpeedSource.CAN, sampledAtMs = 2_000L), 30f, 0L, reverse = true, nowMs = 2_000L)!!
        assertEquals(Source.HOLD, fix.source)
        assertEquals(baseLat, fix.lat, 1e-9)
        assertEquals(baseLng, fix.lng, 1e-9)
    }

    // T7. Vehículo parado (speed 0) → posición mantenida, sin deriva.
    @Test
    fun t7_stoppedVehicleNoDrift() {
        val e = engineWithFirstFix()
        var now = 1_000L
        repeat(10) {
            now += 250L
            val fix = e.predict(SpeedSample(0f, SpeedSource.CAN, sampledAtMs = now), null, 0L, reverse = false, nowMs = now)!!
            assertEquals(Source.HOLD, fix.source)
            assertEquals(baseLat, fix.lat, 1e-9)
            assertEquals(baseLng, fix.lng, 1e-9)
        }
    }

    // T8. Yaw por volante (G6): velocidad y volante constantes N segundos → el rumbo cambia
    //     según el modelo bicicleta; signos opuestos producen deltas opuestos.
    @Test
    fun t8_steeringYawBicycleModel() {
        val cfg = LocationFusionEngine.Config()
        val speed = 13.89f
        val steering = 13f // → roadWheel ≈ 2.5°: yawRate ≈ 13.2°/s, por debajo del clamp (16.2°/s a 50 km/h)
        // Delta esperado por tick de 0.25 s:
        val roadWheel = steering / cfg.steeringToRoadWheelRatio
        val yawRate = (speed / cfg.wheelbaseM) * kotlin.math.tan(Math.toRadians(roadWheel.toDouble()))
        val expectedPerTick = Math.toDegrees(yawRate * 0.25)

        val right = engineWithFirstFix(cfg)
        var now = 1_000L
        var headingR = 0f
        repeat(8) { // 2 s
            now += 250L
            headingR = right.predict(SpeedSample(speed, SpeedSource.CAN, sampledAtMs = now), steering, 0L, false, now)!!.headingDeg
        }
        val expectedTotal = expectedPerTick * 8
        assertEquals(expectedTotal, headingR.toDouble(), expectedTotal * 0.05 + 0.1)

        val left = engineWithFirstFix(cfg)
        now = 1_000L
        var headingL = 0f
        repeat(8) {
            now += 250L
            headingL = left.predict(SpeedSample(speed, SpeedSource.CAN, sampledAtMs = now), -steering, 0L, false, now)!!.headingDeg
        }
        // headingL envuelto a [0,360): el giro a izquierda acaba cerca de 360 - expectedTotal
        val deltaL = if (headingL > 180f) headingL - 360f else headingL
        assertEquals(-expectedTotal, deltaL.toDouble(), expectedTotal * 0.05 + 0.1)
    }

    // T9. Fallback de steering: steeringAngleDeg = null → idéntico a mantener el último rumbo.
    @Test
    fun t9_nullSteeringHoldsHeading() {
        val e = engineWithFirstFix(bearing = 45f)
        val fix = e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 2_000L), null, 0L, reverse = false, nowMs = 2_000L)!!
        assertEquals(45f, fix.headingDeg, 1e-4f)
    }

    // T10. Reloj monotónico: salto de nowMs hacia atrás (y hacia adelante duplicado) → cero desplazamiento sintético.
    @Test
    fun t10_clockJumpZeroDisplacement() {
        val e = engineWithFirstFix()
        // Salto hacia atrás
        val back = e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 500L), null, 0L, reverse = false, nowMs = 500L)!!
        assertEquals(Source.HOLD, back.source)
        assertEquals(baseLat, back.lat, 1e-9)
        // Tick duplicado (dt = 0)
        val dup = e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 500L), null, 0L, reverse = false, nowMs = 500L)!!
        assertEquals(baseLat, dup.lat, 1e-9)
        assertEquals(baseLng, dup.lng, 1e-9)
    }

    // T11. Steering stale: steeringSampleAgeMs > steeringMaxAgeMs → yaw NO integrado; rumbo mantenido (ruta T9).
    @Test
    fun t11_staleSteeringNotIntegrated() {
        val e = engineWithFirstFix(bearing = 90f)
        val fix = e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 2_000L), 200f, steeringSampleAgeMs = 800L, reverse = false, nowMs = 2_000L)!!
        assertEquals(90f, fix.headingDeg, 1e-4f)
    }

    // T12. Clamp de yaw: volantazo a alta velocidad → el cambio de rumbo por tick queda
    //      limitado por yawRateMax derivado de maxLateralAccelG, nunca un giro desbocado.
    @Test
    fun t12_yawRateClamp() {
        val cfg = LocationFusionEngine.Config()
        val e = engineWithFirstFix(cfg)
        val speed = 33.3f // 120 km/h
        val dt = 0.5
        val fix = e.predict(SpeedSample(speed, SpeedSource.CAN, sampledAtMs = 1_500L), 200f, 0L, reverse = false, nowMs = 1_500L)!!
        val yawRateMax = (cfg.maxLateralAccelG * 9.81) / speed
        val maxDeltaDeg = Math.toDegrees(yawRateMax.toDouble() * dt)
        val delta = abs(fix.headingDeg.toDouble())
        assertTrue("delta=$delta should be <= $maxDeltaDeg", delta <= maxDeltaDeg + 1e-3)
        // Y sin clamp habría sido mucho mayor:
        val unclamped = Math.toDegrees(
            (speed / cfg.wheelbaseM) *
                kotlin.math.tan(Math.toRadians((200f / cfg.steeringToRoadWheelRatio).toDouble())) * dt
        )
        assertTrue(unclamped > maxDeltaDeg * 2)
    }

    // T13. Primer fix de mala precisión (> accuracyTrustCeilM) NO ancla estado:
    //      onGpsFix devuelve null y predict() sigue sin estado hasta un fix bueno.
    @Test
    fun t13_badFirstFixIsNotAnchored() {
        val cfg = LocationFusionEngine.Config()
        val e = LocationFusionEngine(cfg)
        e.onVehicleSpeed(13.89f, valid = true)

        // accuracy 80 m > techo 50 m → rechazado, sin estado.
        val bad = e.onGpsFix(baseLat, baseLng, 80f, 0f, true, 1_000L)
        org.junit.Assert.assertNull(bad)
        org.junit.Assert.assertNull(e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 1_250L), null, 0L, reverse = false, nowMs = 1_250L))

        // Llega un fix bueno → ahora sí ancla (GPS_RAW) y predict empieza a moverse.
        val good = e.onGpsFix(baseLat, baseLng, 5f, 0f, true, 1_500L)
        assertNotNull(good)
        assertEquals(Source.GPS_RAW, good!!.source)
        assertEquals(Source.DEAD_RECKONED, e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 1_750L), null, 0L, reverse = false, nowMs = 1_750L)!!.source)
    }

    // T14 (Fase P2, fuente GPS). Simula el escenario real de esta head unit: fixes GPS a
    //     1 Hz con la velocidad tomada del propio GPS (CAN ausente), y el ticker P2
    //     prediciendo a 10 Hz entre fix y fix. Verifica que:
    //       (a) cada tick avanza el punto (no se queda congelado como pasaría sin velocidad),
    //       (b) la predicción al final del hueco de 1 s queda muy cerca del siguiente fix
    //           real → la corrección al re-enganchar es pequeña (movimiento fluido, sin salto).
    @Test
    fun t14_gpsFedPredictionFillsTheOneHzGap() {
        val speed = 13.89f // ~50 km/h, tomada del fix GPS (no del CAN)
        val e = LocationFusionEngine()

        // Fix 1 en t=1000 ms, rumbo Norte. La velocidad se inyecta como si viniera del GPS.
        e.onVehicleSpeed(speed, valid = true)
        assertNotNull(e.onGpsFix(baseLat, baseLng, 5f, 0f, true, 1_000L))

        // Ticker P2 a 10 Hz durante el hueco de 1 s (t=1100..1900).
        var lastLat = baseLat
        var moves = 0
        for (t in 1_100L..1_900L step 100L) {
            val p = e.predict(SpeedSample(speed, SpeedSource.GPS, sampledAtMs = 1_000L), null, 0L, reverse = false, nowMs = t)!!
            assertEquals(Source.DEAD_RECKONED, p.source)
            if (p.lat > lastLat) moves++          // (a) avanza hacia el Norte en cada tick
            lastLat = p.lat
        }
        assertEquals("cada tick debe avanzar el punto", 9, moves)

        // Posición predicha justo antes del fix 2.
        val predicted = e.predict(SpeedSample(speed, SpeedSource.GPS, sampledAtMs = 1_000L), null, 0L, reverse = false, nowMs = 2_000L)!!

        // Fix 2 real ~1 s al Norte (donde el coche realmente está).
        val fix2Lat = baseLat + (speed * 1.0) / 111_320.0
        // Distancia entre lo predicho y el fix real: debe ser pequeña → re-enganche suave.
        val gapM = LocationFusionEngine.distanceM(predicted.lat, predicted.lng, fix2Lat, baseLng)
        assertTrue("predicción a $gapM m del fix real; debería ser < 2 m", gapM < 2.0)
    }

    // T15 (PROPUESTA_CODEX §1, fuente GPS). Sin steering CAN, si el historial de bearing GPS
    //     describe un giro, predict() debe CURVAR el rumbo siguiendo ese arco, no prolongar la
    //     tangente. CLAVE (regresión Codex Alta): se intercalan ticks de predict() de 100 ms
    //     ENTRE los dos fixes GPS, igual que el ticker real. El yaw debe calcularse con el
    //     intervalo entre fixes (~1 s), no con el dt del último tick (~100 ms) que lo inflaría ~10×.
    @Test
    fun t15_gpsBearingCurvesPredictionIntoArc_withInterleavedTicks() {
        val speed = 13.89f
        val fix2Lat = baseLat + (speed * 1.0) / 111_320.0 // ~14 m al Norte, fix plausible
        val e = LocationFusionEngine()
        e.onVehicleSpeed(speed, valid = true)

        // Fix 1: Norte.
        assertNotNull(e.onGpsFix(baseLat, baseLng, 5f, 0f, true, 1_000L))
        // Ticker P2 a 10 Hz durante el hueco de 1 s (pisa lastNowMs en cada tick).
        for (t in 1_100L..1_900L step 100L) {
            e.predict(SpeedSample(speed, SpeedSource.GPS, sampledAtMs = 1_000L), null, 0L, reverse = false, nowMs = t)
        }
        // Fix 2: 1 s después, rumbo girado a 10° (giro derecha de 10°/s real).
        val turn = e.onGpsFix(fix2Lat, baseLng, 5f, 10f, true, 2_000L)!!
        assertEquals(Source.GPS_CORRECTED, turn.source)

        // Predicción a 100 ms del fix. yaw correcto ≈ 10°/s, EMA(0.4) → 4°/s → Δ ≈ 0.4° por 0.1 s.
        // Con el bug (dt 100 ms → 100°/s, EMA 40°/s, saturado al clamp ~16°/s) el Δ sería ~1.6°.
        val p = e.predict(SpeedSample(speed, SpeedSource.GPS, sampledAtMs = 2_000L), null, 0L, reverse = false, nowMs = 2_100L)!!
        assertEquals(Source.DEAD_RECKONED, p.source)
        val delta = p.headingDeg - 10f
        assertTrue("delta=$delta debería ser ~0.4° (no saturado por dt erróneo)", delta in 0.1f..0.8f)
    }

    // T15b. Igual escenario pero giro a la izquierda → el rumbo predicho debe decrecer (arco izq).
    @Test
    fun t15b_gpsBearingLeftTurnArc() {
        val speed = 13.89f
        val fix2Lat = baseLat + (speed * 1.0) / 111_320.0
        val e = LocationFusionEngine()
        e.onVehicleSpeed(speed, valid = true)
        assertNotNull(e.onGpsFix(baseLat, baseLng, 5f, 0f, true, 1_000L))
        for (t in 1_100L..1_900L step 100L) {
            e.predict(SpeedSample(speed, SpeedSource.GPS, sampledAtMs = 1_000L), null, 0L, reverse = false, nowMs = t)
        }
        e.onGpsFix(fix2Lat, baseLng, 5f, 350f, true, 2_000L) // −10° en 1 s
        val p = e.predict(SpeedSample(speed, SpeedSource.GPS, sampledAtMs = 2_000L), null, 0L, reverse = false, nowMs = 2_100L)!!
        val deltaL = if (p.headingDeg > 180f) p.headingDeg - 360f else p.headingDeg
        // 350° de bearing + arco izq → algo por debajo de 350 (≈ −10.4° respecto a Norte).
        assertTrue("deltaL=$deltaL debería ser < −10° (arco izquierda)", deltaL < -10f && deltaL > -10.8f)
    }

    // T16. Sin historial de giro (un solo fix), predict() con steering null NO curva: idéntico a
    //      mantener rumbo (protege T1/T9/T14 — la mejora de arco no debe activarse sin datos).
    @Test
    fun t16_noTurnHistoryKeepsStraight() {
        val e = engineWithFirstFix(bearing = 30f)
        val fix = e.predict(SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 2_000L), null, 0L, reverse = false, nowMs = 2_000L)!!
        assertEquals(30f, fix.headingDeg, 1e-4f)
    }

    @Test
    fun t17_freshGpsSpeedPredictsWithExplicitState() {
        val e = engineWithFirstFix(nowMs = 1_000L)

        val fix = e.predict(
            speedSample = SpeedSample(13.89f, SpeedSource.GPS, sampledAtMs = 1_000L),
            steeringAngleDeg = null,
            steeringSampleAgeMs = Long.MAX_VALUE,
            reverse = false,
            nowMs = 2_500L
        )!!

        assertEquals(Source.DEAD_RECKONED, fix.source)
        assertEquals(FusionState.PREDICTING, fix.state)
    }

    @Test
    fun t18_expiredGpsSpeedCannotMoveTheMarker() {
        val e = engineWithFirstFix(nowMs = 1_000L)

        val fix = e.predict(
            speedSample = SpeedSample(13.89f, SpeedSource.GPS, sampledAtMs = 1_000L),
            steeringAngleDeg = null,
            steeringSampleAgeMs = Long.MAX_VALUE,
            reverse = false,
            nowMs = 3_001L
        )!!

        assertEquals(Source.HOLD, fix.source)
        assertEquals(FusionState.NO_POSITION, fix.state)
        assertEquals(baseLat, fix.lat, 1e-9)
        assertEquals(baseLng, fix.lng, 1e-9)
    }

    @Test
    fun t19_freshCanSpeedAllowsPrediction() {
        val e = engineWithFirstFix(nowMs = 1_000L)

        val fix = e.predict(
            speedSample = SpeedSample(13.89f, SpeedSource.CAN, sampledAtMs = 2_000L),
            steeringAngleDeg = null,
            steeringSampleAgeMs = Long.MAX_VALUE,
            reverse = false,
            nowMs = 2_500L
        )!!

        assertEquals(Source.DEAD_RECKONED, fix.source)
        assertEquals(FusionState.PREDICTING, fix.state)
    }

    @Test
    fun t20_weakGnssCorrectsLessThanLockedGnss() {
        val targetLat = baseLat + 20.0 / 111_320.0
        val locked = engineWithFirstFix()
        val weak = engineWithFirstFix()

        val lockedFix = locked.onGpsFix(
            targetLat,
            baseLng,
            5f,
            null,
            false,
            2_000L,
            quality = GnssFixQuality.LOCKED
        )!!
        val weakFix = weak.onGpsFix(
            targetLat,
            baseLng,
            5f,
            null,
            false,
            2_000L,
            quality = GnssFixQuality.WEAK
        )!!

        val lockedMove = LocationFusionEngine.distanceM(
            baseLat,
            baseLng,
            lockedFix.lat,
            lockedFix.lng
        )
        val weakMove = LocationFusionEngine.distanceM(
            baseLat,
            baseLng,
            weakFix.lat,
            weakFix.lng
        )
        assertEquals(FusionState.GPS_RELIABLE, lockedFix.state)
        assertEquals(FusionState.GPS_WEAK, weakFix.state)
        assertTrue("locked=$lockedMove weak=$weakMove", lockedMove > weakMove)
    }

    @Test
    fun t21_searchingGnssDoesNotRefreshReliablePredictionWindow() {
        val e = engineWithFirstFix(nowMs = 1_000L)
        val searchingFix = e.onGpsFix(
            baseLat,
            baseLng,
            5f,
            0f,
            true,
            12_000L,
            quality = GnssFixQuality.SEARCHING
        )!!
        assertEquals(Source.HOLD, searchingFix.source)
        assertEquals(FusionState.NO_POSITION, searchingFix.state)

        val prediction = e.predict(
            speedSample = SpeedSample(10f, SpeedSource.CAN, sampledAtMs = 13_001L),
            steeringAngleDeg = null,
            steeringSampleAgeMs = Long.MAX_VALUE,
            reverse = false,
            nowMs = 13_001L
        )!!

        assertEquals(Source.HOLD, prediction.source)
        assertEquals(FusionState.NO_POSITION, prediction.state)
    }

    @Test
    fun t22_inaccurateFixNeitherMovesNorRefreshesPredictionWindow() {
        val e = engineWithFirstFix(nowMs = 1_000L)
        val inaccurateLat = baseLat + 200.0 / 111_320.0

        val inaccurate = e.onGpsFix(
            inaccurateLat,
            baseLng,
            80f,
            0f,
            true,
            12_000L,
            quality = GnssFixQuality.LOCKED
        )!!
        assertEquals(Source.HOLD, inaccurate.source)
        assertEquals(baseLat, inaccurate.lat, 1e-9)
        assertEquals(baseLng, inaccurate.lng, 1e-9)

        val prediction = e.predict(
            speedSample = SpeedSample(10f, SpeedSource.CAN, sampledAtMs = 13_001L),
            steeringAngleDeg = null,
            steeringSampleAgeMs = Long.MAX_VALUE,
            reverse = false,
            nowMs = 13_001L
        )!!
        assertEquals(Source.HOLD, prediction.source)
        assertEquals(FusionState.NO_POSITION, prediction.state)
    }

    @Test
    fun t23_recoveryMovesTowardGpsWithoutTeleporting() {
        val e = engineWithFirstFix(nowMs = 1_000L)
        val recoveredLat = baseLat + 200.0 / 111_320.0

        val recovered = e.onGpsFix(
            recoveredLat,
            baseLng,
            5f,
            0f,
            true,
            2_000L,
            quality = GnssFixQuality.LOCKED
        )!!

        val movedM = LocationFusionEngine.distanceM(
            baseLat,
            baseLng,
            recovered.lat,
            recovered.lng
        )
        assertTrue("recovery moved $movedM m", movedM > 0.0)
        assertTrue("recovery teleported $movedM m", movedM < 100.0)
    }

    @Test
    fun t24_fullConfidenceLifecycleTransitionsSafely() {
        val e = engineWithFirstFix(nowMs = 1_000L)

        val weak = e.onGpsFix(
            baseLat,
            baseLng,
            5f,
            0f,
            true,
            2_000L,
            quality = GnssFixQuality.WEAK
        )!!
        val predicting = e.predict(
            SpeedSample(10f, SpeedSource.CAN, sampledAtMs = 2_500L),
            null,
            Long.MAX_VALUE,
            false,
            2_500L
        )!!
        val lost = e.predict(
            SpeedSample(10f, SpeedSource.CAN, sampledAtMs = 13_001L),
            null,
            Long.MAX_VALUE,
            false,
            13_001L
        )!!
        val recovered = e.onGpsFix(
            lost.lat,
            lost.lng,
            5f,
            0f,
            true,
            14_000L,
            quality = GnssFixQuality.LOCKED
        )!!

        assertEquals(FusionState.GPS_WEAK, weak.state)
        assertEquals(FusionState.PREDICTING, predicting.state)
        assertEquals(FusionState.NO_POSITION, lost.state)
        assertEquals(FusionState.GPS_RELIABLE, recovered.state)
    }

    @Test
    fun t25_delayedGpsCallbackDoesNotRefreshReliableWindow() {
        val e = engineWithFirstFix(nowMs = 1_000L)
        val delayed = e.onGpsFix(
            baseLat + 40.0 / 111_320.0,
            baseLng,
            5f,
            0f,
            true,
            nowMs = 12_000L,
            quality = GnssFixQuality.LOCKED,
            sampledAtMs = 500L
        )!!
        assertEquals(Source.HOLD, delayed.source)
        assertEquals(baseLat, delayed.lat, 1e-9)
        assertEquals(baseLng, delayed.lng, 1e-9)

        val prediction = e.predict(
            SpeedSample(10f, SpeedSource.CAN, sampledAtMs = 13_001L),
            null,
            Long.MAX_VALUE,
            false,
            13_001L
        )!!

        assertEquals(Source.HOLD, prediction.source)
        assertEquals(FusionState.NO_POSITION, prediction.state)
    }

    @Test
    fun oldFirstFixCannotAnchorPositionButNewMeasurementCan() {
        val e = LocationFusionEngine()
        assertNull(e.onGpsFix(baseLat, baseLng, 5f, 0f, true, 50_000L, sampledAtMs = 1_000L))
        assertNull(e.predict(SpeedSample(10f, SpeedSource.CAN, 50_100L), null, 0L, false, 50_100L))

        val fresh = e.onGpsFix(baseLat, baseLng, 5f, 0f, true, 50_200L)!!
        assertEquals(Source.GPS_RAW, fresh.source)
    }

    @Test
    fun newerButExpiredMeasurementNeitherMovesNorRenewsReliableWindow() {
        val e = engineWithFirstFix()
        val rejected = e.onGpsFix(baseLat + 0.001, baseLng, 5f, 180f, true,
            nowMs = 50_000L, sampledAtMs = 2_000L)!!
        assertEquals(Source.HOLD, rejected.source)
        assertEquals(baseLat, rejected.lat, 0.0)
        assertEquals(0f, rejected.headingDeg, 0f)

        val prediction = e.predict(SpeedSample(10f, SpeedSource.CAN, 50_100L), null, 0L, false, 50_100L)!!
        assertEquals(Source.HOLD, prediction.source)
    }

    @Test
    fun rejectedDuplicateDoesNotConsumePredictionTime() {
        val e = engineWithFirstFix()
        val rejected = e.onGpsFix(baseLat + 0.001, baseLng, 5f, 180f, true,
            nowMs = 1_500L, sampledAtMs = 1_000L)!!
        assertEquals(Source.HOLD, rejected.source)

        val prediction = e.predict(SpeedSample(10f, SpeedSource.CAN, 2_000L), null, 0L, false, 2_000L)!!
        assertEquals(baseLat + 10.0 / 111_320.0, prediction.lat, 1e-9)
    }

    @Test
    fun validZeroSpeedDoesNotTurnHeadingWithGpsJitter() {
        val e = engineWithFirstFix(bearing = 90f)
        e.onVehicleSpeed(0f, valid = true)
        e.predict(SpeedSample(0f, SpeedSource.GPS, 1_000L), null, 0L, false, 1_900L)

        val jitter = e.onGpsFix(baseLat + 1.0 / 111_320.0, baseLng, 5f, 180f, true, 2_000L)!!

        assertEquals(90f, jitter.headingDeg, 0f)
    }

    @Test
    fun missingSpeedInfersMovementFromGpsIntervalInsteadOfPredictionTick() {
        val e = engineWithFirstFix(bearing = 90f)
        e.onVehicleSpeed(null, valid = false)
        e.predict(null, null, 0L, false, 1_900L)

        val jitter = e.onGpsFix(baseLat + 0.2 / 111_320.0, baseLng, 5f, 180f, true, 2_000L)!!
        assertEquals(90f, jitter.headingDeg, 0f)
        val moving = e.onGpsFix(baseLat + 2.0 / 111_320.0, baseLng, 5f, 180f, true, 3_000L)!!
        assertEquals(180f, moving.headingDeg, 0f)
    }

    @Test
    fun resetDropsGpsAdmissionHistory() {
        val e = engineWithFirstFix(nowMs = 10_000L)
        e.reset()

        val first = e.onGpsFix(baseLat, baseLng, 5f, 0f, true, 11_000L, sampledAtMs = 9_000L)!!

        assertEquals(Source.GPS_RAW, first.source)
    }

    @Test
    fun delayedDeliveryUsesMeasurementIntervalForGpsYaw() {
        val e = engineWithFirstFix()
        val fix = e.onGpsFix(baseLat + 14.0 / 111_320.0, baseLng, 5f, 10f, true,
            nowMs = 3_000L, sampledAtMs = 2_000L)!!

        val predicted = e.predict(SpeedSample(13.89f, SpeedSource.GPS, 2_000L), null, 0L, false, 3_100L)!!

        assertEquals(10f, fix.headingDeg, 0f)
        assertEquals(10.4f, predicted.headingDeg, 0.01f)
    }

    @Test
    fun inaccurateFixDoesNotDiscardDeadReckoningTimeOrAdmissionTimestamp() {
        val e = engineWithFirstFix(nowMs = 1_000L, bearing = 0f)

        val rejected = e.onGpsFix(
            baseLat + 0.01,
            baseLng,
            accuracyM = 80f,
            bearingDeg = 180f,
            hasBearing = true,
            nowMs = 1_500L,
            sampledAtMs = 1_500L
        )!!
        assertEquals(Source.HOLD, rejected.source)

        val predicted = e.predict(
            speedSample = SpeedSample(10f, SpeedSource.CAN, 2_000L),
            steeringAngleDeg = null,
            steeringSampleAgeMs = 0L,
            reverse = false,
            nowMs = 2_000L
        )!!
        assertEquals(Source.DEAD_RECKONED, predicted.source)
        assertEquals(baseLat + 10.0 / 111_320.0, predicted.lat, 1e-9)

        val fallback = e.onGpsFix(
            predicted.lat,
            predicted.lng,
            accuracyM = 20f,
            bearingDeg = 0f,
            hasBearing = true,
            nowMs = 2_100L,
            sampledAtMs = 1_500L
        )!!
        assertEquals(Source.GPS_CORRECTED, fallback.source)
    }
}
