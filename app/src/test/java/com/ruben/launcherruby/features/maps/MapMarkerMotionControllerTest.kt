package com.ruben.launcherruby.features.maps

import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.dynamic.IObjectWrapper
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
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

    @Test
    fun detachMapRemovesMarkerAndNextUpdateCreatesOneWithPreservedIcon() {
        val harness = MotionHarness()
        val icon = bitmapDescriptor()
        harness.controller.setIcon(icon)
        harness.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        harness.controller.update(MOVED_POSITION, 10f, MOVING_SPEED_MPS, 950L)
        val cancelsBeforeDetach = harness.animator.cancelCount

        harness.controller.detachMap()
        harness.controller.update(MOVED_POSITION, 10f, MOVING_SPEED_MPS, 950L)

        assertEquals(2, harness.markers.size)
        assertTrue(harness.markers.first().removed)
        assertSame(icon, harness.createdIcons.first())
        assertSame(icon, harness.createdIcons.last())
        assertEquals(cancelsBeforeDetach + 1, harness.animator.cancelCount)
        assertFalse(harness.animator.released)
    }

    @Test
    fun releaseClearsOwnedReferencesAfterAnimatorAndMarkerFailures() {
        val harness = MotionHarness()
        val icon = bitmapDescriptor()
        harness.controller.setIcon(icon)
        harness.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        val originalMarker = harness.markers.single()
        harness.animator.throwOnRelease = true
        originalMarker.throwOnRemove = true

        val failure = assertThrows(IllegalStateException::class.java) {
            harness.controller.release()
        }

        assertEquals("animator release", failure.message)
        assertEquals(listOf("marker remove"), failure.suppressed.map { it.message })
        assertEquals(1, originalMarker.removeCount)

        harness.animator.throwOnRelease = false
        originalMarker.throwOnRemove = false
        harness.controller.detachMap()
        harness.controller.update(MOVED_POSITION, 0f, MOVING_SPEED_MPS, 950L)

        assertEquals(2, harness.markers.size)
        assertEquals(1, originalMarker.removeCount)
        assertNull(harness.createdIcons.last())
    }

    @Test
    fun detachClearsOwnedReferencesAfterAnimatorAndMarkerFailuresAndKeepsIcon() {
        val harness = MotionHarness()
        val icon = bitmapDescriptor()
        harness.controller.setIcon(icon)
        harness.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        val originalMarker = harness.markers.single()
        harness.animator.throwOnCancel = true
        originalMarker.throwOnRemove = true

        val failure = assertThrows(IllegalStateException::class.java) {
            harness.controller.detachMap()
        }

        assertEquals("animator cancel", failure.message)
        assertEquals(listOf("marker remove"), failure.suppressed.map { it.message })
        assertEquals(1, originalMarker.removeCount)

        harness.animator.throwOnCancel = false
        originalMarker.throwOnRemove = false
        harness.controller.update(MOVED_POSITION, 0f, MOVING_SPEED_MPS, 950L)

        assertEquals(2, harness.markers.size)
        assertEquals(1, originalMarker.removeCount)
        assertSame(icon, harness.createdIcons.last())
    }

    private class MotionHarness {
        var followCamera = true
        var cameraFrameRendered = false
        val animator = FakeMarkerAnimator()
        val markers = mutableListOf<FakeMarkerHandle>()
        val createdIcons = mutableListOf<BitmapDescriptor?>()
        val controller = MapMarkerMotionController(
            markerFactory = MapMarkerFactory { destination, icon ->
                createdIcons += icon
                FakeMarkerHandle().also { marker ->
                    marker.position = destination
                    markers += marker
                }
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
        var removed = false
        var removeCount = 0
        var throwOnRemove = false
        override var position: LatLng = POSITION
        override var rotation: Float = 0f
        override fun setIcon(icon: BitmapDescriptor) = Unit
        override fun remove() {
            removeCount++
            removed = true
            if (throwOnRemove) throw IllegalStateException("marker remove")
        }
    }

    private class FakeMarkerAnimator : MapMarkerAnimator {
        override var duration: Long = 0L
        private var onFrame: (Float) -> Unit = {}
        private var onEnd: () -> Unit = {}
        private var onCancel: () -> Unit = {}
        var cancelCount = 0
        var released = false
        var throwOnCancel = false
        var throwOnRelease = false

        fun attach(onFrame: (Float) -> Unit, onEnd: () -> Unit, onCancel: () -> Unit) {
            this.onFrame = onFrame
            this.onEnd = onEnd
            this.onCancel = onCancel
        }

        fun render(fraction: Float) = onFrame(fraction)
        override fun start() = Unit
        override fun cancel() {
            cancelCount++
            onCancel()
            if (throwOnCancel) throw IllegalStateException("animator cancel")
        }
        override fun release() {
            released = true
            if (throwOnRelease) throw IllegalStateException("animator release")
        }
    }

    private companion object {
        const val MOVING_SPEED_MPS = 5f
        val POSITION = LatLng(40.0, -3.0)
        val MOVED_POSITION = LatLng(40.00001, -3.0)

        fun bitmapDescriptor(): BitmapDescriptor {
            val wrapper = Proxy.newProxyInstance(
                IObjectWrapper::class.java.classLoader,
                arrayOf(IObjectWrapper::class.java)
            ) { _, _, _ -> null } as IObjectWrapper
            return BitmapDescriptor(wrapper)
        }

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
