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
            gate.resolve(cameraPolicy.resolve(90f), cameraFrameHandledOrPending = true)
        )
        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(cameraPolicy.resolve(0f), cameraFrameHandledOrPending = false)
        )
        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(cameraPolicy.resolve(0f), cameraFrameHandledOrPending = false)
        )
        gate.recordApplied(cameraPolicy.resolve(0f))
        assertEquals(
            MapCameraProfileUpdateDecision.UNCHANGED,
            gate.resolve(cameraPolicy.resolve(0f), cameraFrameHandledOrPending = false)
        )
    }

    @Test
    fun markerCameraFrameHandlesProfileChangeWithoutDuplicateUpdate() {
        val gate = MapCameraProfileUpdateGate()
        gate.resolve(cameraPolicy.resolve(0f), cameraFrameHandledOrPending = true)

        assertEquals(
            MapCameraProfileUpdateDecision.CAMERA_FRAME_HANDLES_CHANGE,
            gate.resolve(cameraPolicy.resolve(90f), cameraFrameHandledOrPending = true)
        )
    }

    @Test
    fun lookAheadBoundaryInvalidatesProfileEvenWhenQuantizedZoomIsUnchanged() {
        val gate = MapCameraProfileUpdateGate()
        val belowLookAhead = cameraPolicy.resolve(4.9f)
        val atLookAhead = cameraPolicy.resolve(5f)
        assertEquals(belowLookAhead.zoom, atLookAhead.zoom, 0f)
        gate.resolve(belowLookAhead, cameraFrameHandledOrPending = true)

        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(atLookAhead, cameraFrameHandledOrPending = false)
        )
    }

    @Test
    fun continuousDistanceChangeInsideSameQuantizedProfileDoesNotInvalidateCamera() {
        val gate = MapCameraProfileUpdateGate()
        val first = cameraPolicy.resolve(6f)
        val second = cameraPolicy.resolve(7f)
        assertEquals(first.zoom, second.zoom, 0f)
        gate.resolve(first, cameraFrameHandledOrPending = true)

        assertEquals(
            MapCameraProfileUpdateDecision.UNCHANGED,
            gate.resolve(second, cameraFrameHandledOrPending = false)
        )
    }

    @Test
    fun tiltOnlyChangeRequiresCameraUpdate() {
        val gate = MapCameraProfileUpdateGate()
        val flat = cameraPolicy.resolve(0f)
        gate.recordApplied(flat)
        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(flat.copy(tiltDegrees = 20f), cameraFrameHandledOrPending = false)
        )
    }

    @Test
    fun failedForcedUpdateDoesNotConsumeTheProfileChange() {
        val gate = MapCameraProfileUpdateGate()
        val profile = cameraPolicy.resolve(90f)

        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(profile, cameraFrameHandledOrPending = false)
        )
        assertEquals(
            MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE,
            gate.resolve(profile, cameraFrameHandledOrPending = false)
        )
    }
}
