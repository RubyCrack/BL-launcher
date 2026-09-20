package com.ruben.launcherruby.ui.home.map

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadarMotionSampleResolverTest {

    @Test
    fun validVehicleSpeedWinsOverGpsSpeed() {
        val sample = RadarMotionSampleResolver.resolve(
            location = location(speedMps = 10f, bearingDegrees = 90f),
            vehicleSpeedKmh = 52f,
        )

        assertEquals(52f, sample.speedKmh, 0f)
    }

    @Test
    fun gpsSpeedIsUsedWhenVehicleSpeedIsUnavailableOrInvalid() {
        listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1f).forEach { vehicleSpeed ->
            val sample = RadarMotionSampleResolver.resolve(
                location = location(speedMps = 10f),
                vehicleSpeedKmh = vehicleSpeed,
            )

            assertEquals(36f, sample.speedKmh, 0.001f)
        }
    }

    @Test
    fun unavailableGpsSpeedFallsBackToStopped() {
        val sample = RadarMotionSampleResolver.resolve(
            location = location(speedMps = null),
            vehicleSpeedKmh = null,
        )

        assertEquals(0f, sample.speedKmh, 0f)
    }

    @Test
    fun finiteBearingIsUsedOnlyWhenGpsSampleIsMovingAboveThreshold() {
        val moving = RadarMotionSampleResolver.resolve(
            location = location(speedMps = 0.51f, bearingDegrees = 271f),
            vehicleSpeedKmh = 40f,
        )
        val threshold = RadarMotionSampleResolver.resolve(
            location = location(speedMps = 0.5f, bearingDegrees = 271f),
            vehicleSpeedKmh = 40f,
        )
        val nonFinite = RadarMotionSampleResolver.resolve(
            location = location(speedMps = 1f, bearingDegrees = Float.NaN),
            vehicleSpeedKmh = 40f,
        )
        val missing = RadarMotionSampleResolver.resolve(
            location = location(speedMps = 1f, bearingDegrees = null),
            vehicleSpeedKmh = 40f,
        )

        assertEquals(271f, moving.bearingDegrees)
        assertNull(threshold.bearingDegrees)
        assertNull(nonFinite.bearingDegrees)
        assertNull(missing.bearingDegrees)
    }

    private fun location(speedMps: Float?, bearingDegrees: Float? = null): Location =
        TestLocation(speedMps, bearingDegrees)

    private class TestLocation(
        private val speedMps: Float?,
        private val bearingDegrees: Float?,
    ) : Location("test") {
        override fun hasSpeed(): Boolean = speedMps != null
        override fun getSpeed(): Float = speedMps ?: 0f
        override fun hasBearing(): Boolean = bearingDegrees != null
        override fun getBearing(): Float = bearingDegrees ?: 0f
    }
}
