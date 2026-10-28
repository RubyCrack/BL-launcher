package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapPositionControllerTest {
    @Test fun resetDropsInferenceHistoryEvenAcrossAShortPause() {
        val controller = controller()
        controller.resolveTick(1_000L, 20f, 0f)
        controller.reset()
        assertEquals(0f, controller.effectiveSpeedMps, 0f)
        assertEquals(950L, controller.animationDurationMs)
        controller.resolveTick(1_100L, 0f, 1_000f)
        assertEquals(0f, controller.effectiveSpeedMps, 0f)
    }

    @Test fun longGapDoesNotTurnPastTravelIntoCurrentSpeed() {
        val controller = controller()
        controller.resolveTick(1_000L, 0f, 0f)
        controller.resolveTick(61_000L, 0f, 1_000f)
        assertEquals(0f, controller.effectiveSpeedMps, 0.001f)
        controller.resolveTick(121_000L, 12f, 1_000f)
        assertEquals(12f, controller.effectiveSpeedMps, 0.001f)
    }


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
        assertFalse(controller.shouldFollowMovingCamera(1_249L, calm = false, hasPreviousPosition = true))
        assertTrue(controller.shouldFollowMovingCamera(1_250L, calm = false, hasPreviousPosition = true))

        assertFalse(controller.shouldFollowMovingCamera(1_749L, calm = true, hasPreviousPosition = true))
        assertTrue(controller.shouldFollowMovingCamera(1_750L, calm = true, hasPreviousPosition = true))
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

        assertFalse(controller.shouldFollowMovingCamera(1_249L, calm = false, hasPreviousPosition = true))
        assertTrue(controller.shouldFollowMovingCamera(1_250L, calm = false, hasPreviousPosition = true))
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

    @Test
    fun tenHertzLocationTicksUseOneHundredMillisecondMarkerAnimations() {
        val controller = controller()
        controller.resolveTick(1_000L, 10f, 0f)
        repeat(10) { index ->
            controller.resolveTick(1_100L + index * 100L, 10f, 1f)
            assertEquals(100L, controller.animationDurationMs)
        }
    }

    @Test
    fun frequentFramesRespectFourHertzNormalAndTwoHertzCalmCameraBudget() {
        for ((calm, expectedFrames) in listOf(false to 4, true to 2)) {
            val controller = controller()
            val publications = (1_000L until 2_000L step 10L).count { now ->
                controller.shouldFollowMovingCamera(now, calm, hasPreviousPosition = true)
            }
            assertEquals(expectedFrames, publications)
        }
    }

    @Test
    fun movingCameraBudgetHasNoEarlyPublication() {
        for (calm in listOf(false, true)) {
            val controller = controller()
            assertTrue(controller.shouldFollowMovingCamera(1_000L, calm, true))
            for (offsetMs in 10L until controller.publicationIntervalMs(calm) step 10L) {
                assertFalse(controller.shouldFollowMovingCamera(1_000L + offsetMs, calm, true))
            }
            assertTrue(controller.shouldFollowMovingCamera(1_000L + controller.publicationIntervalMs(calm), calm, true))
        }
    }

    private fun controller() = MapPositionController(
        maxAccuracyM = 80f,
        movingSpeedThresholdMps = 1f,
        stationaryMarkerDeadbandM = 2f,
        cameraMovementThresholdM = 2f,
        calmCameraMovementThresholdM = 6f,
        cameraBearingThresholdDegrees = 5f,
        cameraFrameIntervalMs = 250L,
        calmCameraFrameIntervalMs = 500L,
        minAnimationDurationMs = 100L,
        maxAnimationDurationMs = 2_000L
    )
}
