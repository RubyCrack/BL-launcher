package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMarkerFrameResolverTest {
    private val resolver = MapMarkerFrameResolver(
        rotationThresholdDegrees = 2f,
        movementThresholdDegrees = 2.7e-6
    )

    @Test
    fun resolveInto_reusesCallerOwnedFrame() {
        val frame = MapMarkerFrame()

        resolver.resolveInto(
            output = frame,
            fromLatitude = 0.0,
            fromLongitude = 0.0,
            toLatitude = 1.0,
            toLongitude = 1.0,
            fromBearing = 0f,
            toBearing = 90f,
            fraction = 0.5f,
            lastRenderedBearing = 0f,
            lastRenderedLatitude = 0.0,
            lastRenderedLongitude = 0.0
        )

        assertEquals(0.5, frame.latitude, 0.000001)
        assertEquals(0.5, frame.longitude, 0.000001)
        assertEquals(45f, frame.bearing, 0.001f)
        assertTrue(frame.updatePosition)
        assertTrue(frame.updateBearing)

        resolver.resolveInto(
            output = frame,
            fromLatitude = 40.0,
            fromLongitude = -3.0,
            toLatitude = 40.000001,
            toLongitude = -3.000001,
            fromBearing = 10f,
            toBearing = 11f,
            fraction = 1f,
            lastRenderedBearing = 10f,
            lastRenderedLatitude = 40.0,
            lastRenderedLongitude = -3.0
        )

        assertFalse(frame.updatePosition)
        assertFalse(frame.updateBearing)
    }

    @Test
    fun bearingUsesShortestPathAcrossNorth() {
        val frame = MapMarkerFrame()
        resolver.resolveInto(
            output = frame,
            fromLatitude = 0.0,
            fromLongitude = 0.0,
            toLatitude = 1.0,
            toLongitude = 1.0,
            fromBearing = 350f,
            toBearing = 10f,
            fraction = 0.5f,
            lastRenderedBearing = 350f,
            lastRenderedLatitude = 0.0,
            lastRenderedLongitude = 0.0
        )

        assertEquals(0f, frame.bearing, 0.001f)
        assertEquals(0.5, frame.latitude, 0.000001)
        assertEquals(0.5, frame.longitude, 0.000001)
    }

    @Test
    fun bearingThresholdUsesCircularAngularDistance() {
        val frame = MapMarkerFrame()
        resolver.resolveInto(
            output = frame,
            fromLatitude = 0.0,
            fromLongitude = 0.0,
            toLatitude = 0.0,
            toLongitude = 0.0,
            fromBearing = 350f,
            toBearing = 10f,
            fraction = 0.5f,
            lastRenderedBearing = 359f,
            lastRenderedLatitude = 0.0,
            lastRenderedLongitude = 0.0
        )

        assertFalse(frame.updateBearing)
    }

    @Test
    fun tinyMovementAndRotationDoNotRequestMarkerWrites() {
        val frame = MapMarkerFrame()
        resolver.resolveInto(
            output = frame,
            fromLatitude = 40.0,
            fromLongitude = -3.0,
            toLatitude = 40.000001,
            toLongitude = -3.000001,
            fromBearing = 10f,
            toBearing = 11f,
            fraction = 1f,
            lastRenderedBearing = 10f,
            lastRenderedLatitude = 40.0,
            lastRenderedLongitude = -3.0
        )

        assertFalse(frame.updateBearing)
        assertFalse(frame.updatePosition)
    }

    @Test
    fun predictsWhetherDestinationCanProduceACameraFrame() {
        assertFalse(
            resolver.willUpdatePosition(
                latitude = 40.0,
                longitude = -3.0,
                lastRenderedLatitude = 40.0,
                lastRenderedLongitude = -3.0
            )
        )
        assertTrue(
            resolver.willUpdatePosition(
                latitude = 40.000003,
                longitude = -3.0,
                lastRenderedLatitude = 40.0,
                lastRenderedLongitude = -3.0
            )
        )
    }

    @Test
    fun frameDeltaGateSkipsAnimatorNoise() {
        assertFalse(resolver.shouldRenderFraction(lastFraction = 0.50f, fraction = 0.53f, minDelta = 0.04f))
        assertTrue(resolver.shouldRenderFraction(lastFraction = 0.50f, fraction = 0.54f, minDelta = 0.04f))
    }

    @Test
    fun finalAnimatorFrameIsNeverSkipped() {
        assertTrue(
            resolver.shouldRenderFraction(
                lastFraction = 0.98f,
                fraction = 1f,
                minDelta = 0.04f
            )
        )
    }
}
