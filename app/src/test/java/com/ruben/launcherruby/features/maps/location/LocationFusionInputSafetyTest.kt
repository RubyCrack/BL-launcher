package com.ruben.launcherruby.features.maps.location

import org.junit.Assert.*
import org.junit.Test

class LocationFusionInputSafetyTest {
    @Test fun searchingGnssCannotAnchorOrMoveTheReliablePositionAndHeading() {
        val empty = LocationFusionEngine()
        assertNull(empty.onGpsFix(0.0, 0.0, 5f, 180f, true, 1_000L,
            quality = GnssFixQuality.SEARCHING))
        assertNotNull(empty.onGpsFix(40.0, -3.0, 5f, 90f, true, 1_000L,
            quality = GnssFixQuality.LOCKED))

        val engine = anchored()
        val searching = requireNotNull(engine.onGpsFix(0.0, 0.0, 5f, 270f, true, 2_000L,
            quality = GnssFixQuality.SEARCHING))
        assertEquals(LocationFusionEngine.Source.HOLD, searching.source)
        assertEquals(40.0, searching.lat, 0.0)
        assertEquals(-3.0, searching.lng, 0.0)
        assertEquals(90f, searching.headingDeg, 0f)
        val expired = engine.tick(now = 13_001L)
        assertEquals(LocationFusionEngine.Source.HOLD, expired.source)
    }

    @Test fun inaccurateTunnelSamplesNeverMoveOrRotateTheLastReliableFix() {
        val engine = anchored()
        repeat(15) { index ->
            val now = 2_000L + index * 1_000L
            val result = requireNotNull(engine.onGpsFix(0.0, 0.0, 150f, 270f, true, now))
            assertEquals(LocationFusionEngine.Source.HOLD, result.source)
            assertEquals(40.0, result.lat, 0.0)
            assertEquals(-3.0, result.lng, 0.0)
            assertEquals(90f, result.headingDeg, 0f)
        }
        assertEquals(LocationFusionEngine.Source.HOLD, engine.tick(now = 17_001L).source)
    }

    private fun anchored(bearing: Float? = 90f) = LocationFusionEngine().apply {
        onVehicleSpeed(10f, true)
        assertNotNull(onGpsFix(40.0, -3.0, 5f, bearing, bearing != null, 1_000L))
    }

    private fun LocationFusionEngine.tick(speed: Float = 10f, steering: Float? = null, age: Long = 0L,
                                          now: Long = 1_100L) =
        requireNotNull(predict(SpeedSample(speed, SpeedSource.CAN, now), steering, age, false, now))

    @Test fun predictionWaitsForHeadingThenRecoversAndResetForgetsIt() {
        val engine = anchored(bearing = null)
        val hold = engine.tick()
        assertEquals(LocationFusionEngine.Source.HOLD, hold.source)
        assertEquals(40.0, hold.lat, 0.0)
        assertEquals(-3.0, hold.lng, 0.0)
        engine.onGpsFix(40.0, -3.0, 5f, 90f, true, 1_200L)
        val moving = engine.tick(now = 1_300L)
        assertEquals(LocationFusionEngine.Source.DEAD_RECKONED, moving.source)
        assertEquals(40.0, moving.lat, 1e-9)
        assertTrue(moving.lng > -3.0)
        engine.reset()
        engine.onVehicleSpeed(10f, true)
        engine.onGpsFix(40.0, -3.0, 5f, null, false, 2_000L)
        assertEquals(LocationFusionEngine.Source.HOLD, engine.tick(now = 2_100L).source)
    }

    @Test fun invalidGpsCannotAnchorOrConsumeTheTimestampOfAHealthyReplacement() {
        val invalid = listOf(
            doubleArrayOf(Double.NaN, -3.0, 5.0, 90.0),
            doubleArrayOf(Double.POSITIVE_INFINITY, -3.0, 5.0, 90.0),
            doubleArrayOf(91.0, -3.0, 5.0, 90.0),
            doubleArrayOf(40.0, Double.NaN, 5.0, 90.0),
            doubleArrayOf(40.0, -181.0, 5.0, 90.0),
            doubleArrayOf(40.0, -3.0, Double.NaN, 90.0),
            doubleArrayOf(40.0, -3.0, Double.POSITIVE_INFINITY, 90.0),
            doubleArrayOf(40.0, -3.0, -1.0, 90.0),
            doubleArrayOf(40.0, -3.0, 5.0, Double.NaN),
            doubleArrayOf(40.0, -3.0, 5.0, Double.POSITIVE_INFINITY)
        )
        for ((lat, lng, accuracy, bearing) in invalid) {
            val engine = LocationFusionEngine()
            assertNull(engine.onGpsFix(lat, lng, accuracy.toFloat(), bearing.toFloat(), true, 1_000L))
            assertNotNull(engine.onGpsFix(40.0, -3.0, 5f, 90f, true, 1_000L))
        }
    }

    @Test fun badGpsKeepsTheLastPositionAndDoesNotRefreshThePredictionWindow() {
        val engine = anchored()
        val invalid = requireNotNull(engine.onGpsFix(Double.NaN, -3.0, 5f, 90f, true, 12_000L))
        assertEquals(LocationFusionEngine.Source.HOLD, invalid.source)
        assertEquals(40.0, invalid.lat, 0.0)
        assertEquals(-3.0, invalid.lng, 0.0)
        assertEquals(LocationFusionEngine.Source.HOLD, engine.tick(now = 13_001L).source)
        val recovered = requireNotNull(engine.onGpsFix(40.0, -3.0, 5f, 90f, true, 13_100L))
        assertTrue(recovered.lat.isFinite() && recovered.lng.isFinite())
        assertEquals(LocationFusionEngine.Source.DEAD_RECKONED, engine.tick(now = 13_200L).source)
    }

    @Test fun nonFiniteSpeedIsRejectedAtBothVehicleAndPredictionInputs() {
        for (speed in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val engine = LocationFusionEngine()
            engine.onVehicleSpeed(speed, true)
            val first = requireNotNull(engine.onGpsFix(40.0, -3.0, 5f, 90f, true, 1_000L))
            assertEquals(0f, first.speedMps, 0f)
            val hold = engine.tick(speed)
            assertEquals(LocationFusionEngine.Source.HOLD, hold.source)
            assertEquals(40.0, hold.lat, 0.0)
            assertEquals(-3.0, hold.lng, 0.0)
            assertEquals(LocationFusionEngine.Source.DEAD_RECKONED, engine.tick(now = 1_200L).source)
        }
    }

    @Test fun invalidOrFutureSteeringBehavesLikeAnUnavailableSample() {
        val straight = anchored().tick()
        for ((steering, age) in listOf(Float.NaN to 0L, Float.POSITIVE_INFINITY to 0L,
                Float.NEGATIVE_INFINITY to 0L, 30f to -1L)) {
            val result = anchored().tick(steering = steering, age = age)
            assertEquals(straight.lat, result.lat, 0.0)
            assertEquals(straight.lng, result.lng, 0.0)
            assertEquals(straight.headingDeg, result.headingDeg, 0f)
        }
    }

    @Test fun predictionCannotCommitCoordinatesOutsideTheGeographicBounds() {
        val engine = anchored()
        val hold = engine.tick(speed = Float.MAX_VALUE)
        assertEquals(LocationFusionEngine.Source.HOLD, hold.source)
        assertEquals(40.0, hold.lat, 0.0)
        assertEquals(-3.0, hold.lng, 0.0)
        val recovered = engine.tick(now = 1_200L)
        assertTrue(recovered.lat.isFinite() && recovered.lng in -180.0..180.0)
    }
}
