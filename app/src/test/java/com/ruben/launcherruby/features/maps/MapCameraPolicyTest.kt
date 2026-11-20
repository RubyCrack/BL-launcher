package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapCameraPolicyTest {
    @Test fun fixedProfileIsStableAndUsesFlatTilt() {
        val policy = MapCameraPolicy()
        val fixed = policy.fixedProfile()
        assertEquals(17f, fixed.zoom, 0f)
        assertEquals(0f, fixed.tiltDegrees, 0f)
        for (speed in listOf(0f, 5f, 20f, 50f, 120f)) {
            policy.resolve(speed)
            assertSame(fixed, policy.fixedProfile())
            assertEquals(0f, policy.resolve(speed).tiltDegrees, 0f)
        }
    }

    private val policy = MapCameraPolicy()

    @Test
    fun resolve_returnsExactCalibrationProfiles() {
        assertProfile(0f, zoom = 17.4f, distanceM = 0f, directional = false)
        assertProfile(20f, zoom = 17.2f, distanceM = 15f, directional = true)
        assertProfile(50f, zoom = 16.7f, distanceM = 35f, directional = true)
        assertProfile(90f, zoom = 16.1f, distanceM = 60f, directional = true)
        assertProfile(120f, zoom = 15.7f, distanceM = 80f, directional = true)
        assertProfile(160f, zoom = 15.7f, distanceM = 80f, directional = true)
    }

    @Test
    fun resolve_interpolatesDistanceAndQuantizesZoomToOneDecimal() {
        val profile = policy.resolve(speedKmh = 40f)

        assertEquals(16.9f, profile.zoom, 0.001f)
        assertEquals(28.333f, profile.forwardDistanceM, 0.001f)
        assertEquals(0f, profile.tiltDegrees, 0f)
        assertTrue(profile.usesDirectionalFollow)
    }

    @Test
    fun resolve_usesNoLookAheadBelowFiveKmh() {
        val profile = policy.resolve(speedKmh = 4.9f)

        assertEquals(0f, profile.forwardDistanceM, 0f)
        assertFalse(profile.usesDirectionalFollow)
    }

    @Test
    fun resolve_invalidSpeedFallsBackToStoppedProfile() {
        val nan = policy.resolve(Float.NaN)
        val infinity = policy.resolve(Float.POSITIVE_INFINITY)
        val negative = policy.resolve(-1f)

        listOf(nan, infinity, negative).forEach { profile ->
            assertEquals(17.4f, profile.zoom, 0f)
            assertEquals(0f, profile.forwardDistanceM, 0f)
            assertFalse(profile.usesDirectionalFollow)
        }
    }

    @Test
    fun project_usesGeodesicDestination() {
        val projected = policy.project(
            position = GeoCoordinate(latitude = 0.0, longitude = 0.0),
            bearingDegrees = 90f,
            distanceM = 1_000f
        )

        assertEquals(0.0, projected.latitude, 0.000001)
        assertEquals(0.008993, projected.longitude, 0.000001)
    }

    @Test
    fun project_wrapsLongitudeAtAntimeridian() {
        val projected = policy.project(
            position = GeoCoordinate(latitude = 0.0, longitude = 179.999),
            bearingDegrees = 90f,
            distanceM = 1_000f
        )

        assertEquals(-179.992007, projected.longitude, 0.000001)
    }

    @Test
    fun resolveZoom_matchesResolveProfileZoomAcrossRangeAndInvalidInputs() {
        for (speed in listOf(-5f, Float.NaN, Float.POSITIVE_INFINITY, 0f, 4.9f, 20f, 40f, 50f, 90f, 120f, 160f)) {
            assertEquals(policy.resolve(speed).zoom, policy.resolveZoom(speed), 0f)
        }
    }

    private fun assertProfile(speedKmh: Float, zoom: Float, distanceM: Float, directional: Boolean) {
        val profile = policy.resolve(speedKmh)

        assertEquals(zoom, profile.zoom, 0f)
        assertEquals(distanceM, profile.forwardDistanceM, 0f)
        assertEquals(0f, profile.tiltDegrees, 0f)
        assertEquals(directional, profile.usesDirectionalFollow)
    }
}
