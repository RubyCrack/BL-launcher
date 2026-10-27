package com.ruben.launcherruby.ui.home.map

import android.location.Location
import com.ruben.launcherruby.features.maps.location.movingGpsBearing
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

    @Test
    fun sharedGpsBearingRejectsStoppedMissingOrInvalidSpeed() {
        for (speed in listOf(null, -1f, 0f, 0.5f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val fix = location(speedMps = speed, bearingDegrees = 90f)
            assertNull("speed=$speed", fix.movingGpsBearing())
            assertNull("vehicle speed cannot validate GPS bearing", RadarMotionSampleResolver.resolve(fix, 40f).bearingDegrees)
        }
        assertEquals(0f, location(speedMps = 0.51f, bearingDegrees = 0f).movingGpsBearing())
        assertNull(location(speedMps = 1f, bearingDegrees = Float.NEGATIVE_INFINITY).movingGpsBearing())
        assertNull(location(speedMps = 1f).movingGpsBearing())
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
