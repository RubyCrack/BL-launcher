package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathTest {
    @Test
    fun isValidCoordinate_acceptsBoundariesAndRejectsOutOfRangeOrNonFinite() {
        assertTrue(GeoMath.isValidCoordinate(0.0, 0.0))
        assertTrue(GeoMath.isValidCoordinate(-90.0, -180.0))
        assertTrue(GeoMath.isValidCoordinate(90.0, 180.0))

        assertFalse(GeoMath.isValidCoordinate(-90.0001, 0.0))
        assertFalse(GeoMath.isValidCoordinate(90.0001, 0.0))
        assertFalse(GeoMath.isValidCoordinate(0.0, -180.0001))
        assertFalse(GeoMath.isValidCoordinate(0.0, 180.0001))
        assertFalse(GeoMath.isValidCoordinate(Double.NaN, 0.0))
        assertFalse(GeoMath.isValidCoordinate(0.0, Double.NaN))
        assertFalse(GeoMath.isValidCoordinate(Double.POSITIVE_INFINITY, 0.0))
        assertFalse(GeoMath.isValidCoordinate(0.0, Double.NEGATIVE_INFINITY))
    }

    @Test
    fun wrap360_normalizesPositiveAndNegativeAngles() {
        assertEquals(0f, GeoMath.wrap360(0f), 0.0001f)
        assertEquals(0f, GeoMath.wrap360(360f), 0.0001f)
        assertEquals(0f, GeoMath.wrap360(-360f), 0.0001f)
        assertEquals(1f, GeoMath.wrap360(361f), 0.0001f)
        assertEquals(359f, GeoMath.wrap360(-1f), 0.0001f)
        assertEquals(359f, GeoMath.wrap360(-361f), 0.0001f)
        assertEquals(5.5f, GeoMath.wrap360(725.5f), 0.0001f)
    }

    @Test
    fun wrap180_normalizesAcrossAntipode() {
        assertEquals(0f, GeoMath.wrap180(0f), 0.0001f)
        assertEquals(-180f, GeoMath.wrap180(180f), 0.0001f)
        assertEquals(-180f, GeoMath.wrap180(-180f), 0.0001f)
        assertEquals(-179f, GeoMath.wrap180(181f), 0.0001f)
        assertEquals(179f, GeoMath.wrap180(-181f), 0.0001f)
        assertEquals(-10f, GeoMath.wrap180(350f), 0.0001f)
        assertEquals(-180f, GeoMath.wrap180(540f), 0.0001f)
    }

    @Test
    fun shortestAngleDelta_wrapsAcrossZeroInBothDirections() {
        assertEquals(10f, GeoMath.shortestAngleDelta(355f, 5f), 0.0001f)
        assertEquals(-10f, GeoMath.shortestAngleDelta(5f, 355f), 0.0001f)
        assertEquals(90f, GeoMath.shortestAngleDelta(0f, 90f), 0.0001f)
        assertEquals(-90f, GeoMath.shortestAngleDelta(90f, 0f), 0.0001f)
        assertEquals(10f, GeoMath.shortestAngleDelta(720f, 370f), 0.0001f)
    }
}
