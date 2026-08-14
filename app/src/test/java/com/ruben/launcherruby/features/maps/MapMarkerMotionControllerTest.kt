package com.ruben.launcherruby.features.maps

import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.BitmapDescriptor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMarkerMotionControllerTest {
    @Test
    fun identicalOrSubthresholdDestinationDoesNotPromiseCameraFrame() {
        val harness = MotionHarness()
        harness.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)

        val identical = harness.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        val subthreshold = harness.controller.update(
            LatLng(POSITION.latitude + 0.000001, POSITION.longitude + 0.000001),
            0f,
            MOVING_SPEED_MPS,
            950L
        )

        assertFalse(identical.cameraFrameHandledOrPending)
        assertFalse(subthreshold.cameraFrameHandledOrPending)
    }

    @Test
    fun pausedAutoCenterDoesNotPromiseCameraFrame() {
        val harness = MotionHarness()
        harness.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        harness.followCamera = false

        val update = harness.controller.update(MOVED_POSITION, 0f, MOVING_SPEED_MPS, 950L)
        harness.animator.render(1f)

        assertFalse(update.cameraFrameHandledOrPending)
        assertFalse(harness.cameraFrameRendered)
    }

    @Test
    fun movingDestinationWithActiveFollowPromisesAndRendersCameraFrame() {
        val harness = MotionHarness()
        harness.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)

        val update = harness.controller.update(MOVED_POSITION, 0f, MOVING_SPEED_MPS, 950L)
        harness.animator.render(1f)

        assertTrue(update.cameraFrameHandledOrPending)
        assertTrue(harness.cameraFrameRendered)
    }

    private class MotionHarness {
        var followCamera = true
        var cameraFrameRendered = false
        val animator = FakeMarkerAnimator()
        private val marker = FakeMarkerHandle()
        val controller = MapMarkerMotionController(
            markerFactory = MapMarkerFactory { destination, _ ->
                marker.position = destination
                marker
            },
            positionController = positionController(),
            shouldFollowCamera = { followCamera },
            onInitialPosition = { _, _ -> followCamera },
            onCameraFrame = { _, _ -> cameraFrameRendered = true },
            movingSpeedThresholdMps = 1.5f,
            defaultAnimationDurationMs = 950L,
            animatorFactory = MapMarkerAnimatorFactory { _, onFrame, onEnd, onCancel ->
                animator.attach(onFrame, onEnd, onCancel)
                animator
            }
        )
    }

    private class FakeMarkerHandle : MapMarkerHandle {
        override var position: LatLng = POSITION
        override var rotation: Float = 0f
        override fun setIcon(icon: BitmapDescriptor) = Unit
    }

    private class FakeMarkerAnimator : MapMarkerAnimator {
        override var duration: Long = 0L
        private var onFrame: (Float) -> Unit = {}
        private var onEnd: () -> Unit = {}
        private var onCancel: () -> Unit = {}

        fun attach(onFrame: (Float) -> Unit, onEnd: () -> Unit, onCancel: () -> Unit) {
            this.onFrame = onFrame
            this.onEnd = onEnd
            this.onCancel = onCancel
        }

        fun render(fraction: Float) = onFrame(fraction)
        override fun start() = Unit
        override fun cancel() = Unit
        override fun release() = Unit
    }

    private companion object {
        const val MOVING_SPEED_MPS = 5f
        val POSITION = LatLng(40.0, -3.0)
        val MOVED_POSITION = LatLng(40.00001, -3.0)

        fun positionController() = MapPositionController(
            maxAccuracyM = 50f,
            movingSpeedThresholdMps = 1.5f,
            stationaryMarkerDeadbandM = 4f,
            cameraMovementThresholdM = 2f,
            calmCameraMovementThresholdM = 4f,
            cameraBearingThresholdDegrees = 3f,
            cameraFrameIntervalMs = 100L,
            calmCameraFrameIntervalMs = 200L,
            minAnimationDurationMs = 100L,
            maxAnimationDurationMs = 2_000L
        )
    }
}
