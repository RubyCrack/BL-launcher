package com.ruben.launcherruby.features.maps.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocationFusionSpeedResolverTest {

    @Test
    fun validCanSpeedHasPriorityOverGps() {
        val gps = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 1_000L)

        val resolved = LocationFusionSpeedResolver.resolve(
            canSpeedKmh = 72,
            gpsSample = gps,
            nowMs = 2_000L
        )!!

        assertEquals(SpeedSource.CAN, resolved.source)
        assertEquals(20f, resolved.speedMps, 0.001f)
        assertEquals(2_000L, resolved.sampledAtMs)
    }

    @Test
    fun zeroCanSentinelFallsBackToFreshGps() {
        val gps = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 1_000L)

        val resolved = LocationFusionSpeedResolver.resolve(
            canSpeedKmh = 0,
            gpsSample = gps,
            nowMs = 2_000L
        )

        assertEquals(gps, resolved)
    }

    @Test
    fun expiredGpsSpeedIsRejected() {
        val resolved = LocationFusionSpeedResolver.resolve(
            canSpeedKmh = null,
            gpsSample = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 1_000L),
            nowMs = 3_001L
        )

        assertNull(resolved)
    }

    @Test
    fun futureDatedGpsSpeedIsRejected() {
        val resolved = LocationFusionSpeedResolver.resolve(
            canSpeedKmh = null,
            gpsSample = SpeedSample(10f, SpeedSource.GPS, sampledAtMs = 2_001L),
            nowMs = 2_000L
        )

        assertNull(resolved)
    }

    @Test
    fun negativeCanAndGpsSpeedsAreRejected() {
        val resolved = LocationFusionSpeedResolver.resolve(
            canSpeedKmh = -1,
            gpsSample = SpeedSample(-1f, SpeedSource.GPS, sampledAtMs = 2_000L),
            nowMs = 2_000L
        )

        assertNull(resolved)
    }
}
