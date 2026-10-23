package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.*
import org.junit.Test

class ClassicCompassTapeResolverTest {
    @Test fun deltaDegreesHandlesWrapAroundCorrectly() {
        assertEquals(0f, ClassicCompassTapeResolver.deltaDegrees(0f, 0f), 0.01f)
        assertEquals(-10f, ClassicCompassTapeResolver.deltaDegrees(350f, 0f), 0.01f)
        assertEquals(10f, ClassicCompassTapeResolver.deltaDegrees(10f, 0f), 0.01f)
        assertEquals(10f, ClassicCompassTapeResolver.deltaDegrees(0f, 350f), 0.01f)
        assertEquals(-10f, ClassicCompassTapeResolver.deltaDegrees(0f, 10f), 0.01f)
    }

    @Test fun absentBearingNeverBecomesNorth() {
        assertNull(ClassicCompassTapeResolver.normalize(null))
    }

    @Test fun zeroIsValidNorth() {
        assertEquals(0f, ClassicCompassTapeResolver.normalize(0f)!!, 0f)
    }

    @Test fun negativeBearingWrapsIntoTheCircle() {
        assertEquals(359f, ClassicCompassTapeResolver.normalize(-1f)!!, 0f)
    }

    @Test fun multipleTurnsReduceToOneCircle() {
        assertEquals(1f, ClassicCompassTapeResolver.normalize(721f)!!, 0f)
        assertEquals(359f, ClassicCompassTapeResolver.normalize(-721f)!!, 0f)
    }

    @Test fun fullTurnIsRealNorth() {
        assertEquals(0f, ClassicCompassTapeResolver.normalize(360f)!!, 0f)
    }

    @Test fun nanBearingIsUnavailable() {
        assertNull(ClassicCompassTapeResolver.normalize(Float.NaN))
    }

    @Test fun infiniteBearingsAreUnavailable() {
        assertNull(ClassicCompassTapeResolver.normalize(Float.POSITIVE_INFINITY))
        assertNull(ClassicCompassTapeResolver.normalize(Float.NEGATIVE_INFINITY))
    }

    @Test fun crossingNorthClockwiseUsesTwoDegrees() {
        assertEquals(2f, ClassicCompassTapeResolver.deltaDegrees(1f, 359f), 0f)
    }

    @Test fun crossingNorthCounterclockwiseUsesTwoDegrees() {
        assertEquals(-2f, ClassicCompassTapeResolver.deltaDegrees(359f, 1f), 0f)
    }

    @Test fun interpolationCrossesNorthClockwiseWithoutPassingSouth() {
        assertEquals(0f, ClassicCompassTapeResolver.interpolate(359f, 1f, 0.5f), 0.001f)
        assertEquals(1f, ClassicCompassTapeResolver.interpolate(359f, 1f, 1f), 0.001f)
    }

    @Test fun interpolationCrossesNorthCounterclockwiseWithoutPassingSouth() {
        assertEquals(0f, ClassicCompassTapeResolver.interpolate(1f, 359f, 0.5f), 0.001f)
        assertEquals(359f, ClassicCompassTapeResolver.interpolate(1f, 359f, 1f), 0.001f)
    }

    @Test fun interpolationStartsAtTheCurrentRenderedHeading() {
        assertEquals(90f, ClassicCompassTapeResolver.interpolate(90f, 180f, 0f), 0f)
        assertEquals(135f, ClassicCompassTapeResolver.interpolate(90f, 180f, 0.5f), 0f)
    }

    @Test fun centeredProjectionPointsToZenithAtFullOpacity() {
        var calls = 0
        ClassicCompassTapeResolver.project(0f) { x, y, alpha ->
            calls++
            assertEquals(0f, x, 0.0001f)
            assertEquals(-1f, y, 0.0001f)
            assertEquals(1f, alpha, 0f)
        }
        assertEquals(1, calls)
    }

    @Test fun clockwiseProjectionFadesTowardTheRight() {
        var projected = false
        ClassicCompassTapeResolver.project(45f) { x, y, alpha ->
            projected = true
            assertEquals(0.70710677f, x, 0.0001f)
            assertEquals(-0.70710677f, y, 0.0001f)
            assertEquals(0.75f, alpha, 0f)
        }
        assertTrue(projected)
    }

    @Test fun counterclockwiseProjectionFadesTowardTheLeft() {
        var projected = false
        ClassicCompassTapeResolver.project(-45f) { x, y, alpha ->
            projected = true
            assertEquals(-0.70710677f, x, 0.0001f)
            assertEquals(-0.70710677f, y, 0.0001f)
            assertEquals(0.75f, alpha, 0f)
        }
        assertTrue(projected)
    }

    @Test fun markersOutsideTheFieldOfViewAreNotProjected() {
        for (delta in listOf(-180f, -90.1f, 90.1f, 180f)) {
            ClassicCompassTapeResolver.project(delta) { _, _, _ -> fail("Invisible marker $delta") }
        }
    }

    @Test fun fieldOfViewEdgesHaveNoVisibleInk() {
        for (delta in listOf(-90f, 90f)) {
            ClassicCompassTapeResolver.project(delta) { _, _, alpha -> assertEquals(0f, alpha, 0f) }
        }
    }

    @Test fun invalidProjectionInputsNeverReachCanvas() {
        for (delta in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            ClassicCompassTapeResolver.project(delta) { _, _, _ -> fail("Invalid projection") }
        }
    }
}
