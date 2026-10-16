package com.ruben.launcherruby.features.maps.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocationFusionSpeedResolverTest {

    @Test
    fun validCanSpeedHasPriorityOverGps() {
        val gps = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 1_000L)
        val can = SpeedSample(20f, SpeedSource.CAN, sampledAtMs = 1_900L)

        val resolved = LocationFusionSpeedResolver.resolve(
            canSample = can,
            gpsSample = gps,
            nowMs = 2_000L
        )!!

        assertEquals(can, resolved)
    }

    @Test
    fun zeroCanSentinelFallsBackToFreshGps() {
        val gps = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 1_000L)

        val resolved = LocationFusionSpeedResolver.resolve(
            canSample = null,
            gpsSample = gps,
            nowMs = 2_000L
        )

        assertEquals(gps, resolved)
    }

    @Test
    fun expiredGpsSpeedIsRejected() {
        val resolved = LocationFusionSpeedResolver.resolve(
            canSample = null,
            gpsSample = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 1_000L),
            nowMs = 3_001L
        )

        assertNull(resolved)
    }

    @Test
    fun futureDatedGpsSpeedIsRejected() {
        val resolved = LocationFusionSpeedResolver.resolve(
            canSample = null,
            gpsSample = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 2_001L),
            nowMs = 2_000L
        )

        assertNull(resolved)
    }

    @Test
    fun expiredCanFallsBackToFreshGps() {
        val gps = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 2_000L)

        val resolved = LocationFusionSpeedResolver.resolve(
            canSample = SpeedSample(20f, SpeedSource.CAN, sampledAtMs = 1_000L),
            gpsSample = gps,
            nowMs = 2_501L
        )

        assertEquals(gps, resolved)
    }

    @Test
    fun negativeCanAndGpsSpeedsAreRejected() {
        val resolved = LocationFusionSpeedResolver.resolve(
            canSample = SpeedSample(-1f, SpeedSource.CAN, sampledAtMs = 2_000L),
            gpsSample = SpeedSample(-1f, SpeedSource.GPS, sampledAtMs = 2_000L),
            nowMs = 2_000L
        )

        assertNull(resolved)
    }

    @Test
    fun gpsTimestampUsesTheFixMonotonicClock() {
        assertEquals(
            1_234L,
            LocationFusionSpeedResolver.gpsSampledAtMs(
                elapsedRealtimeNanos = 1_234_999_999L,
                nowMs = 2_000L
            )
        )
    }

    @Test
    fun futureGpsTimestampIsRejected() {
        assertEquals(
            0L,
            LocationFusionSpeedResolver.gpsSampledAtMs(
                elapsedRealtimeNanos = 2_001_000_000L,
                nowMs = 2_000L
            )
        )
    }
    @Test
    fun nonFiniteSpeedsCannotOverrideAHealthyFallback() {
        val gps = SpeedSample(10f, SpeedSource.GPS, 2_000L)
        for (speed in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(gps, LocationFusionSpeedResolver.resolve(
                SpeedSample(speed, SpeedSource.CAN, 2_000L), gps, 2_000L))
            assertNull(LocationFusionSpeedResolver.resolve(null,
                SpeedSample(speed, SpeedSource.GPS, 2_000L), 2_000L))
        }
    }

}
