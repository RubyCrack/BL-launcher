package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Test

class MapCameraProfileUpdateGateTest {

    private val cameraPolicy = MapCameraPolicy()

    @Test
    fun profileChangeForcesExactlyOneUpdateWhenMarkerHasNoCameraFrame() {
        val gate = MapCameraProfileUpdateGate()

        assertEquals(
            MapCameraProfileUpdateDecision.CAMERA_FRAME_HANDLES_CHANGE,
            gate.resolve(cameraPolicy.resolve(90f), cameraUpdateHandled = true)
        )
        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(cameraPolicy.resolve(0f), cameraUpdateHandled = false)
        )
        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(cameraPolicy.resolve(0f), cameraUpdateHandled = false)
        )
        gate.recordApplied(cameraPolicy.resolve(0f))
        assertEquals(
            MapCameraProfileUpdateDecision.UNCHANGED,
            gate.resolve(cameraPolicy.resolve(0f), cameraUpdateHandled = false)
        )
    }

    @Test
    fun markerCameraFrameHandlesProfileChangeWithoutDuplicateUpdate() {
        val gate = MapCameraProfileUpdateGate()
        gate.resolve(cameraPolicy.resolve(0f), cameraUpdateHandled = true)

        assertEquals(
            MapCameraProfileUpdateDecision.CAMERA_FRAME_HANDLES_CHANGE,
            gate.resolve(cameraPolicy.resolve(90f), cameraUpdateHandled = true)
        )
    }

    @Test
    fun lookAheadBoundaryInvalidatesProfileEvenWhenQuantizedZoomIsUnchanged() {
        val gate = MapCameraProfileUpdateGate()
        val belowLookAhead = cameraPolicy.resolve(4.9f)
        val atLookAhead = cameraPolicy.resolve(5f)
        assertEquals(belowLookAhead.zoom, atLookAhead.zoom, 0f)
        gate.resolve(belowLookAhead, cameraUpdateHandled = true)

        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(atLookAhead, cameraUpdateHandled = false)
        )
    }

    @Test
    fun continuousDistanceChangeInsideSameQuantizedProfileDoesNotInvalidateCamera() {
        val gate = MapCameraProfileUpdateGate()
        val first = cameraPolicy.resolve(6f)
        val second = cameraPolicy.resolve(7f)
        assertEquals(first.zoom, second.zoom, 0f)
        gate.resolve(first, cameraUpdateHandled = true)

        assertEquals(
            MapCameraProfileUpdateDecision.UNCHANGED,
            gate.resolve(second, cameraUpdateHandled = false)
        )
    }

    @Test
    fun failedForcedUpdateDoesNotConsumeTheProfileChange() {
        val gate = MapCameraProfileUpdateGate()
        val profile = cameraPolicy.resolve(90f)

        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(profile, cameraUpdateHandled = false)
        )
        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(profile, cameraUpdateHandled = false)
        )
    }
}
