package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapPositionControllerTest {

    @Test
    fun inaccurateFix_isRejected() {
        val controller = controller()

        assertFalse(controller.acceptsLocation(hasAccuracy = true, accuracyM = 81f))
        assertTrue(controller.acceptsLocation(hasAccuracy = false, accuracyM = 500f))
    }

    @Test
    fun tick_ignoresTinyInferenceAndClampsAnimationDuration() {
        val controller = controller()
        controller.resolveTick(nowMs = 1_000L, gpsSpeedMps = 0f, inferredDistanceM = 0f)

        controller.resolveTick(
            nowMs = 1_050L,
            gpsSpeedMps = 2f,
            inferredDistanceM = 1f
        )

        assertEquals(2f, controller.effectiveSpeedMps)
        assertEquals(100L, controller.animationDurationMs)
    }

    @Test
    fun tick_boundsInferredSpeedFromPreviousEffectiveSpeed() {
        val controller = controller()
        controller.resolveTick(nowMs = 1_000L, gpsSpeedMps = 4f, inferredDistanceM = 0f)

        controller.resolveTick(
            nowMs = 2_000L,
            gpsSpeedMps = 1f,
            inferredDistanceM = 1_000f
        )

        assertEquals(16f, controller.effectiveSpeedMps)
    }

    @Test
    fun tick_preservesGpsSpeedWhenItExceedsInferredSpeedBound() {
        val controller = controller()
        controller.resolveTick(nowMs = 1_000L, gpsSpeedMps = 4f, inferredDistanceM = 0f)

        controller.resolveTick(
            nowMs = 2_000L,
            gpsSpeedMps = 30f,
            inferredDistanceM = 1_000f
        )

        assertEquals(30f, controller.effectiveSpeedMps)
    }

    @Test
    fun tick_doesNotInferSpeedForNonPositiveIntervals() {
        val controller = controller()
        controller.resolveTick(nowMs = 1_000L, gpsSpeedMps = 4f, inferredDistanceM = 0f)

        controller.resolveTick(
            nowMs = 1_000L,
            gpsSpeedMps = 1f,
            inferredDistanceM = 1_000f
        )

        assertEquals(1f, controller.effectiveSpeedMps)
    }

    @Test
    fun stationaryDeadband_skipsSmallMarkerMovement() {
        val controller = controller()

        assertFalse(controller.shouldAnimateMarker(speedMps = 0f, distanceToTargetM = 1.9f))
        assertTrue(controller.shouldAnimateMarker(speedMps = 0f, distanceToTargetM = 2f))
        assertTrue(controller.shouldAnimateMarker(speedMps = 2f, distanceToTargetM = 0.1f))
    }

    @Test
    fun movingCamera_respectsNormalAndCalmFrameIntervals() {
        val controller = controller()

        assertTrue(controller.shouldFollowMovingCamera(1_000L, calm = false, hasPreviousPosition = true))
        assertFalse(controller.shouldFollowMovingCamera(1_049L, calm = false, hasPreviousPosition = true))
        assertTrue(controller.shouldFollowMovingCamera(1_050L, calm = false, hasPreviousPosition = true))

        assertFalse(controller.shouldFollowMovingCamera(1_249L, calm = true, hasPreviousPosition = true))
        assertTrue(controller.shouldFollowMovingCamera(1_250L, calm = true, hasPreviousPosition = true))
    }

    @Test
    fun firstMovingCameraFrame_isNeverThrottled() {
        val controller = controller()

        assertTrue(controller.shouldFollowMovingCamera(10L, calm = false, hasPreviousPosition = false))
    }

    @Test
    fun forcedProfileUpdateSharesTheMovingCameraCadence() {
        val controller = controller()

        controller.recordCameraFollowFrame(1_000L)

        assertFalse(controller.shouldFollowMovingCamera(1_049L, calm = false, hasPreviousPosition = true))
        assertTrue(controller.shouldFollowMovingCamera(1_050L, calm = false, hasPreviousPosition = true))
    }

    @Test
    fun stationaryCamera_requiresDistanceOrBearingThreshold() {
        val controller = controller()

        assertFalse(controller.shouldMoveStationaryCamera(1.9f, 4.9f, calm = false))
        assertTrue(controller.shouldMoveStationaryCamera(2f, 0f, calm = false))
        assertTrue(controller.shouldMoveStationaryCamera(0f, 5f, calm = false))
        assertFalse(controller.shouldMoveStationaryCamera(5.9f, 0f, calm = true))
        assertTrue(controller.shouldMoveStationaryCamera(6f, 0f, calm = true))
    }

    private fun controller() = MapPositionController(
        maxAccuracyM = 80f,
        movingSpeedThresholdMps = 1f,
        stationaryMarkerDeadbandM = 2f,
        cameraMovementThresholdM = 2f,
        calmCameraMovementThresholdM = 6f,
        cameraBearingThresholdDegrees = 5f,
        cameraFrameIntervalMs = 50L,
        calmCameraFrameIntervalMs = 200L,
        minAnimationDurationMs = 100L,
        maxAnimationDurationMs = 2_000L
    )
}
