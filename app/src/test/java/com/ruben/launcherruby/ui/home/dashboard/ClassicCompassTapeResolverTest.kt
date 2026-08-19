package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicCompassTapeResolverTest {

    @Test
    fun northHeadingPlacesNorthAtTopZenith() {
        val markers = ClassicCompassTapeResolver.resolveVisibleMarkers(0f)
        val north = markers.firstOrNull { it.label == "N" }
        assertNotNull("N must be visible when heading North", north)
        assertEquals(270f, north!!.screenAngleDegrees, 0.01f)
        assertEquals(1f, north.alphaFraction, 0.01f)
        assertTrue(north.isNorth)
        assertTrue(north.isMajor)

        val east = markers.firstOrNull { it.label == "E" }
        assertNotNull("E must be visible at the right edge", east)
        assertEquals(360f, east!!.screenAngleDegrees, 0.01f)
        assertEquals(0f, east.alphaFraction, 0.01f)

        val west = markers.firstOrNull { it.label == "O" }
        assertNotNull("O must be visible at the left edge", west)
        assertEquals(180f, west!!.screenAngleDegrees, 0.01f)
        assertEquals(0f, west.alphaFraction, 0.01f)

        val south = markers.firstOrNull { it.label == "S" }
        assertEquals("S must be hidden when heading North (out of 180° FOV)", null, south)
    }

    @Test
    fun westHeadingPlacesWestAtTopZenith() {
        val markers = ClassicCompassTapeResolver.resolveVisibleMarkers(270f)
        val west = markers.firstOrNull { it.label == "O" }
        assertNotNull("O must be visible when heading West", west)
        assertEquals(270f, west!!.screenAngleDegrees, 0.01f)
        assertEquals(1f, west.alphaFraction, 0.01f)

        val north = markers.firstOrNull { it.label == "N" }
        assertNotNull("N must be at right edge", north)
        assertEquals(360f, north!!.screenAngleDegrees, 0.01f)

        val south = markers.firstOrNull { it.label == "S" }
        assertNotNull("S must be at left edge", south)
        assertEquals(180f, south!!.screenAngleDegrees, 0.01f)
    }

    @Test
    fun eastHeadingPlacesEastAtTopZenith() {
        val markers = ClassicCompassTapeResolver.resolveVisibleMarkers(90f)
        val east = markers.firstOrNull { it.label == "E" }
        assertNotNull("E must be at top zenith", east)
        assertEquals(270f, east!!.screenAngleDegrees, 0.01f)
        assertEquals(1f, east.alphaFraction, 0.01f)
    }

    @Test
    fun deltaDegreesHandlesWrapAroundCorrectly() {
        assertEquals(0f, ClassicCompassTapeResolver.deltaDegrees(0f, 0f), 0.01f)
        assertEquals(-10f, ClassicCompassTapeResolver.deltaDegrees(350f, 0f), 0.01f)
        assertEquals(10f, ClassicCompassTapeResolver.deltaDegrees(10f, 0f), 0.01f)
        assertEquals(10f, ClassicCompassTapeResolver.deltaDegrees(0f, 350f), 0.01f)
        assertEquals(-10f, ClassicCompassTapeResolver.deltaDegrees(0f, 10f), 0.01f)
    }

    @Test
    fun ticksGeneratedEveryTenDegreesWithinFov() {
        val ticks = ClassicCompassTapeResolver.resolveVisibleTicks(0f)
        assertTrue("Must have multiple ticks in 180° FOV", ticks.size >= 18)
        val centerTick = ticks.firstOrNull { it.screenAngleDegrees == 270f }
        assertNotNull(centerTick)
        assertTrue(centerTick!!.isMajor)
    }
}
