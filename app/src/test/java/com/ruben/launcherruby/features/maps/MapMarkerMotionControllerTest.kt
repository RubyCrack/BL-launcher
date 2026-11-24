package com.ruben.launcherruby.features.maps

import com.google.android.gms.maps.model.LatLng
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkEvent
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkHandle
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkRegistry
import com.ruben.launcherruby.core.thermal.ThermalLevel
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
    fun burstRetargetKeepsOneAnimatorAndReachesLatestPoseOnMonotonicClock() {
        val h = MotionHarness()
        h.controller.update(POSITION, 350f, MOVING_SPEED_MPS, 100L)
        h.controller.update(LatLng(40.001, -3.0), 10f, MOVING_SPEED_MPS, 100L)
        val cancels = h.animator.cancelCount
        h.animator.renderAt(0.5f, 50L)
        val visible = h.markers.single().position
        val latest = LatLng(40.003, -3.0)

        h.controller.update(latest, 30f, MOVING_SPEED_MPS, 200L)
        h.animator.renderAt(1f, 100L) // Old animator cycle ended, latest segment did not.

        assertEquals(1, h.animator.startCount)
        assertEquals(cancels, h.animator.cancelCount)
        assertEquals(visible.latitude + (latest.latitude - visible.latitude) / 4,
            h.markers.single().position.latitude, 1e-9)
        assertEquals(7.5f, h.markers.single().rotation, 0.01f)
        h.animator.renderAt(0.2f, 250L)
        assertEquals(latest, h.markers.single().position)
        assertEquals(30f, h.markers.single().rotation, 0f)
        val writes = h.markers.single().positionWrites
        h.animator.renderAt(0.3f, 300L)
        assertEquals(writes, h.markers.single().positionWrites)
    }

    @Test
    fun retargetKeepsCalmBudgetAndCommitsLatestFinalPoseWhenItOpens() {
        val h = MotionHarness()
        h.calm = true
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.controller.update(LatLng(40.001, -3.0), 90f, MOVING_SPEED_MPS, 100L)
        h.animator.renderAt(0.1f, 10L)
        val writes = h.markers.single().positionWrites
        val latest = LatLng(40.002, -3.0)
        h.controller.update(latest, 91f, MOVING_SPEED_MPS, 100L)
        h.animator.renderAt(1f, 100L)
        assertEquals(writes, h.markers.single().positionWrites)
        h.animator.renderAt(0.1f, 110L)
        assertEquals(writes, h.markers.single().positionWrites)
        h.animator.renderAt(0.2f, 210L)
        assertEquals(latest, h.markers.single().position)
        assertEquals(91f, h.markers.single().rotation, 0f)
        assertEquals(1, h.animator.startCount)
    }

    @Test
    fun completedOrCancelledClockCannotPublishAfterResumeOrNewMarker() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 100L)
        h.controller.pause()
        h.controller.resume()
        val marker = h.markers.single()
        val writes = marker.positionWrites
        h.animator.renderAt(0.1f, 10L)
        assertEquals(writes, marker.positionWrites)
        assertEquals(MOVED_POSITION, marker.position)
        h.controller.detachMap()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.animator.renderAt(0.8f, 80L)
        assertEquals(POSITION, h.markers.last().position)
        assertEquals(1, h.markers.last().positionWrites)
    }

    @Test
    fun retargetDuringThrottlingContinuesFromInterpolatedPose() {
        val h = MotionHarness()
        h.calm = true
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 200L)
        h.controller.update(LatLng(40.002, -3.0), 90f, MOVING_SPEED_MPS, 200L)
        h.animator.renderAt(0.25f, 50L)
        h.animator.renderAt(0.5f, 100L)
        val visible = h.markers.single().position
        h.controller.update(LatLng(40.004, -3.0), 180f, MOVING_SPEED_MPS, 200L)
        h.animator.renderAt(0.25f, 250L)
        assertEquals(40.001 + (40.004 - 40.001) * 0.75,
            h.markers.single().position.latitude, 1e-9)
        assertTrue(h.markers.single().position.latitude > visible.latitude)
        assertEquals(1, h.animator.startCount)
    }

    @Test
    fun tenHertzTargetsKeepTwoHundredMillisecondPublicationBudgetAndStopAfterSettling() {
        val h = MotionHarness()
        h.calm = true
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.controller.update(LatLng(40.001, -3.0), 10f, MOVING_SPEED_MPS, 100L)
        val publications = mutableListOf<Long>()
        var previousWrites = h.markers.single().positionWrites
        var latest = LatLng(40.001, -3.0)
        for (timeMs in 10L..1_300L step 10L) {
            h.animator.nowMs = timeMs
            if (timeMs <= 1_000L && timeMs % 100L == 0L) {
                latest = LatLng(40.001 + timeMs * 0.000001, -3.0)
                h.controller.update(latest, 10f, MOVING_SPEED_MPS, 100L)
            }
            h.animator.renderAt(0.1f, timeMs)
            val writes = h.markers.single().positionWrites
            if (writes != previousWrites) publications += timeMs
            previousWrites = writes
        }
        assertTrue(publications.zipWithNext().all { (first, second) -> second - first >= 200L })
        assertEquals(latest, h.markers.single().position)
        assertEquals(1, h.animator.startCount)
        assertEquals(1, h.animator.cancelCount)
    }

    @Test
    fun disabledAnimationsCommitLatestPoseWithoutStartingClock() {
        val h = MotionHarness()
        h.animator.animationsEnabled = false
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 100L)
        val latest = LatLng(40.002, -3.0)
        h.controller.update(latest, 180f, MOVING_SPEED_MPS, 100L)
        assertEquals(latest, h.markers.single().position)
        assertEquals(180f, h.markers.single().rotation, 0f)
        assertEquals(0, h.animator.startCount)
    }

    @Test
    fun returningToRenderedPoseCancelsTheOldRouteWithoutStartingAnEmptyAnimation() {
        for (speed in listOf(MOVING_SPEED_MPS, 0f)) {
            val h = MotionHarness()
            h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
            h.controller.update(MOVED_POSITION, 0f, MOVING_SPEED_MPS, 950L)
            val starts = h.animator.startCount
            val cancels = h.animator.cancelCount

            val update = h.controller.update(POSITION, 0f, speed, 950L)

            assertEquals(starts, h.animator.startCount)
            assertEquals(cancels + 1, h.animator.cancelCount)
            assertFalse(update.cameraFrameHandledOrPending)
            assertEquals(POSITION, h.markers.single().position)
        }
    }

    @Test
    fun returningToAnIntermediateRenderedPoseAlsoAvoidsAnEmptyAnimation() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.animator.render(0.5f)
        val visible = h.markers.single().position
        val starts = h.animator.startCount

        val update = h.controller.update(visible, 0f, MOVING_SPEED_MPS, 950L)

        assertEquals(starts, h.animator.startCount)
        assertFalse(update.cameraFrameHandledOrPending)
    }

    @Test
    fun returningToRenderedPositionWithAnotherBearingStillAnimatesTheRotation() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 0f, MOVING_SPEED_MPS, 950L)
        val starts = h.animator.startCount

        h.controller.update(POSITION, 90f, MOVING_SPEED_MPS, 950L)
        h.animator.render(1f)

        assertEquals(starts, h.animator.startCount)
        assertEquals(POSITION, h.markers.single().position)
        assertEquals(90f, h.markers.single().rotation, 0f)
    }

    @Test
    fun firstMarkerUsesInitialBearingWithoutWaitingForAnotherFix() {
        val registry = MapWorkRegistry()
        val h = MotionHarness(registry.register())

        h.controller.update(POSITION, 90f, MOVING_SPEED_MPS, 950L)

        assertEquals(90f, h.markers.single().rotation, 0f)
        assertEquals(0, h.animator.startCount)
        assertEquals(1L, registry.snapshot(1_000L).counts[MapWorkEvent.MARKER_ROTATION.ordinal])
        h.controller.update(MOVED_POSITION, 91f, MOVING_SPEED_MPS, 950L)
        h.animator.render(0.5f)
        assertEquals(1, h.markers.single().rotationWrites)
    }

    @Test
    fun repeatedTargetKeepsRunningAnimationAndPendingCameraFrameEvenAfterStopping() {
        val h = MotionHarness()
        val destination = LatLng(POSITION.latitude + 0.0001, POSITION.longitude)
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(destination, 90f, MOVING_SPEED_MPS, 950L)
        h.animator.render(0.5f)
        val starts = h.animator.startCount
        val cancels = h.animator.cancelCount

        val repeated = h.controller.update(destination, 90f, 0f, 100L)

        assertTrue(repeated.cameraFrameHandledOrPending)
        assertEquals(starts, h.animator.startCount)
        assertEquals(cancels, h.animator.cancelCount)
        assertEquals(950L, h.animator.duration)
        h.animator.render(0.75f)
        assertEquals(POSITION.latitude + (destination.latitude - POSITION.latitude) * (h.animator.nowMs.toFloat() / 950L),
            h.markers.single().position.latitude, 1e-9)
        assertEquals(90f * h.animator.nowMs / 950L, h.markers.single().rotation, 0.01f)
    }

    @Test
    fun repeatedCompletedTargetDoesNotRestartOrPromiseCameraFrame() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)
        h.animator.render(1f)
        val starts = h.animator.startCount
        val cancels = h.animator.cancelCount

        val repeated = h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)

        assertFalse(repeated.cameraFrameHandledOrPending)
        assertEquals(starts, h.animator.startCount)
        assertEquals(cancels, h.animator.cancelCount)
    }

    @Test
    fun repeatedTargetStillPromisesFinalCameraFrameInsideSpatialDeadband() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)
        h.animator.render(0.9f)
        val frames = h.cameraFrames.size

        val repeated = h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)

        assertTrue(repeated.cameraFrameHandledOrPending)
        h.animator.render(1f)
        assertEquals(frames + 1, h.cameraFrames.size)
        assertEquals(MOVED_POSITION, h.cameraFrames.last())
        assertEquals(1, h.animator.startCount)
    }

    @Test
    fun repeatedRunningTargetDoesNotPromiseCameraFrameWhenFollowIsPaused() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)
        h.followCamera = false

        val repeated = h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)

        assertFalse(repeated.cameraFrameHandledOrPending)
        assertEquals(1, h.animator.startCount)
    }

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

    @Test
    fun pauseCancelsAnimatorAndLateTicksCannotPublishMarkerOrCamera() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)
        h.animator.render(0.4f)
        val marker = h.markers.single()
        val positionWrites = marker.positionWrites
        val rotationWrites = marker.rotationWrites
        val cameraFrames = h.cameraFrames.size
        val cancels = h.animator.cancelCount

        h.controller.pause()
        h.animator.render(0.8f)

        assertEquals(cancels + 1, h.animator.cancelCount)
        assertEquals(positionWrites, marker.positionWrites)
        assertEquals(rotationWrites, marker.rotationWrites)
        assertEquals(cameraFrames, h.cameraFrames.size)
    }

    @Test
    fun pausedUpdatesOnlyRestoreNewestDestinationAndBearingWithoutReplay() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)
        h.controller.pause()
        val marker = h.markers.single()
        val writes = marker.positionWrites
        val starts = h.animator.startCount
        val frames = h.cameraFrames.size
        val latest = LatLng(40.01, -3.02)

        assertFalse(h.controller.update(MOVED_POSITION, 180f, MOVING_SPEED_MPS, 950L).cameraFrameHandledOrPending)
        assertFalse(h.controller.update(latest, 270f, MOVING_SPEED_MPS, 950L).cameraFrameHandledOrPending)
        h.animator.render(1f)
        assertEquals(writes, marker.positionWrites)
        assertEquals(starts, h.animator.startCount)
        assertEquals(frames, h.cameraFrames.size)

        h.controller.resume()
        assertEquals(latest, marker.position)
        assertEquals(270f, marker.rotation, 0f)
        assertEquals(listOf(latest), h.cameraFrames.drop(frames))
        assertEquals(starts, h.animator.startCount)
        h.animator.render(0.5f)
        h.controller.resume()
        assertEquals(latest, marker.position)
        assertEquals(frames + 1, h.cameraFrames.size)
        val next = LatLng(latest.latitude + 0.0002, latest.longitude)
        h.controller.update(next, 280f, MOVING_SPEED_MPS, 950L)
        h.animator.render(0.5f)
        assertEquals(latest.latitude + 0.0001, marker.position.latitude, 1e-9)
        assertEquals(275f, marker.rotation, 0.01f)
    }

    @Test
    fun pauseBeforeFirstFixDefersCreationAndResumeKeepsGesturePause() {
        val h = MotionHarness()
        h.followCamera = false
        h.controller.pause()
        h.controller.update(POSITION, 180f, MOVING_SPEED_MPS, 950L)
        h.controller.update(MOVED_POSITION, 270f, MOVING_SPEED_MPS, 950L)
        assertTrue(h.markers.isEmpty())
        assertEquals(0, h.animator.startCount)
        assertTrue(h.initialPositions.isEmpty())

        h.controller.resume()
        assertEquals(MOVED_POSITION, h.markers.single().position)
        assertEquals(270f, h.markers.single().rotation, 0f)
        assertTrue(h.cameraFrames.isEmpty())
        assertTrue(h.initialPositions.isEmpty())
    }

    @Test
    fun detachAndReleaseDuringPauseCannotResurrectOldMarker() {
        for (release in listOf(false, true)) {
            val h = MotionHarness()
            h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
            h.controller.pause()
            h.controller.update(MOVED_POSITION, 90f, MOVING_SPEED_MPS, 950L)
            if (release) h.controller.release() else h.controller.detachMap()
            h.animator.render(1f)
            h.controller.resume()
            h.controller.resume()
            assertEquals(1, h.markers.size)
            assertTrue(h.markers.single().removed)
            assertTrue(h.cameraFrames.isEmpty())
        }
    }

    @Test
    fun iconChangeDuringPauseIsAppliedOnlyOnResume() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.pause()
        val icon = bitmapDescriptor()
        h.controller.setIcon(icon)
        assertTrue(h.markers.single().icons.isEmpty())
        h.controller.resume()
        assertEquals(listOf(icon), h.markers.single().icons)
    }

    @Test fun workCountersMatchSdkWritesAndStayStillWhilePaused() {
        val registry = MapWorkRegistry()
        val h = MotionHarness(registry.register())
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        val marker = h.markers.single()
        val initialWrites = marker.positionWrites
        h.controller.update(MOVED_POSITION, 45f, MOVING_SPEED_MPS, 950L)
        h.animator.render(0.5f)
        h.animator.render(1f)
        val snapshot = registry.snapshot(1_000)
        assertEquals((marker.positionWrites - initialWrites).toLong(), snapshot.counts[MapWorkEvent.MARKER_POSITION.ordinal])
        assertEquals(marker.rotationWrites.toLong(), snapshot.counts[MapWorkEvent.MARKER_ROTATION.ordinal])
        assertEquals(1L, snapshot.counts[MapWorkEvent.MARKER_ANIMATION_START.ordinal])
        h.controller.pause()
        h.controller.update(POSITION, 90f, MOVING_SPEED_MPS, 950L)
        h.animator.render(1f)
        assertEquals(snapshot.counts, registry.snapshot(2_000).counts)
        h.controller.resume()
        assertEquals((marker.positionWrites - initialWrites).toLong(), registry.snapshot(3_000).counts[MapWorkEvent.MARKER_POSITION.ordinal])
        assertEquals(marker.rotationWrites.toLong(), registry.snapshot(3_000).counts[MapWorkEvent.MARKER_ROTATION.ordinal])
    }

    @Test fun shortAnimationDoesNotPublishEveryAnimatorCallback() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.controller.update(LatLng(40.001, -3.0), 90f, MOVING_SPEED_MPS, 100L)
        h.animator.renderAt(0.1f, 10L)
        val writes = h.markers.single().positionWrites
        h.animator.renderAt(0.2f, 20L)
        h.animator.renderAt(0.4f, 40L)
        assertEquals(writes, h.markers.single().positionWrites)
        h.animator.renderAt(0.6f, 60L)
        assertEquals(writes + 1, h.markers.single().positionWrites)
    }

    @Test fun retargetingForGpsBurstDoesNotResetPublicationBudget() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.controller.update(LatLng(40.001, -3.0), 90f, MOVING_SPEED_MPS, 100L)
        h.animator.renderAt(0.1f, 10L)
        val writes = h.markers.single().positionWrites
        h.controller.update(LatLng(40.002, -3.0), 100f, MOVING_SPEED_MPS, 100L)
        h.animator.renderAt(0.5f, 20L)
        assertEquals(writes, h.markers.single().positionWrites)
        h.animator.renderAt(0.8f, 60L)
        assertEquals(writes + 1, h.markers.single().positionWrites)
    }

    @Test fun retargetStartsFromLastPublishedStateWithoutReadingSdk() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(LatLng(40.002, -3.0), 90f, MOVING_SPEED_MPS, 950L)
        h.animator.renderAt(0.5f, 475L)
        val marker = h.markers.single()
        val publishedPosition = marker.position
        val publishedBearing = marker.rotation
        val positionReads = marker.positionReads
        val rotationReads = marker.rotationReads

        h.controller.update(LatLng(40.004, -3.0), 135f, MOVING_SPEED_MPS, 950L)

        assertEquals(positionReads, marker.positionReads)
        assertEquals(rotationReads, marker.rotationReads)
        h.animator.renderAt(0.5f, 950L)
        assertEquals((publishedPosition.latitude + 40.004) / 2, marker.position.latitude, 1e-9)
        assertEquals((publishedBearing + 135f) / 2, marker.rotation, 0.01f)
    }

    @Test fun interruptedGpsBurstDoesNotReadSdkState() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        val marker = h.markers.single()
        val positionReads = marker.positionReads
        val rotationReads = marker.rotationReads

        repeat(1_000) { index ->
            h.controller.update(LatLng(40.0 + (index + 1) * 0.00001, -3.0),
                (index % 360).toFloat(), MOVING_SPEED_MPS, 100L)
            h.animator.renderAt(0.5f, (index + 1) * 100L)
        }

        assertEquals(positionReads, marker.positionReads)
        assertEquals(rotationReads, marker.rotationReads)
    }

    @Test fun calmModeChangesBudgetDuringAnimationAndEventuallyCommitsExactPose() {
        val h = MotionHarness()
        val destination = LatLng(40.001, -3.0)
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 950L)
        h.controller.update(destination, 90f, MOVING_SPEED_MPS, 950L)
        h.animator.renderAt(0.1f, 10L)
        h.calm = true
        val writes = h.markers.single().positionWrites
        h.animator.renderAt(0.2f, 60L)
        h.animator.renderAt(0.3f, 209L)
        assertEquals(writes, h.markers.single().positionWrites)
        h.animator.renderAt(0.4f, 210L)
        assertEquals(writes + 1, h.markers.single().positionWrites)
        h.animator.renderAt(1f, 950L)
        assertEquals(destination, h.markers.single().position)
        assertEquals(90f, h.markers.single().rotation, 0f)
    }

    @Test fun longAnimationCanPublishSmallFractionAfterTimeBudget() {
        val h = MotionHarness()
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 2_000L)
        h.controller.update(LatLng(40.01, -3.0), 90f, MOVING_SPEED_MPS, 2_000L)
        h.animator.renderAt(0.01f, 10L)
        val writes = h.markers.single().positionWrites
        h.animator.renderAt(0.035f, 60L)
        assertEquals(writes + 1, h.markers.single().positionWrites)
    }

    @Test fun finalFrameCommitsSubthresholdDestinationExactly() {
        val h = MotionHarness()
        val destination = LatLng(POSITION.latitude + 0.000001, POSITION.longitude)
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 100L)
        h.controller.update(destination, 1f, MOVING_SPEED_MPS, 100L)
        h.animator.renderAt(1f, 100L)
        assertEquals(destination, h.markers.single().position)
        assertEquals(1f, h.markers.single().rotation, 0f)
    }

    @Test fun oneHertzFixesPublishIntermediateCameraPosesWithoutExtrapolating() {
        val h = MotionHarness()
        val first = LatLng(POSITION.latitude + 0.001, POSITION.longitude)
        h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 1_000L)
        assertTrue(h.controller.update(first, 90f, MOVING_SPEED_MPS, 1_000L).cameraFrameHandledOrPending)
        assertTrue(h.cameraFrames.isEmpty())
        for (timeMs in 50L..1_000L step 50L) h.animator.renderAt(0f, timeMs)
        assertEquals(20, h.cameraFrames.size)
        assertTrue(h.cameraFrames.first().latitude > POSITION.latitude)
        assertTrue(h.cameraFrames.first().latitude < first.latitude)
        assertEquals(first, h.cameraFrames.last())
        h.animator.renderAt(0f, 2_000L)
        assertEquals(20, h.cameraFrames.size)
        val second = LatLng(first.latitude + 0.001, first.longitude)
        h.controller.update(second, 100f, MOVING_SPEED_MPS, 1_000L)
        h.followCamera = false // A map gesture gives the user camera ownership.
        h.animator.renderAt(0f, 2_500L)
        assertEquals(20, h.cameraFrames.size)
        h.controller.pause()
        val position = h.markers.single().position
        h.animator.renderAt(0f, 3_000L)
        assertEquals(position, h.markers.single().position)
    }

    @Test fun cameraUsesItsOwnBudgetAndAlwaysSettlesOnTheFinalAcceptedFix() {
        for (calm in listOf(false, true)) {
            val h = MotionHarness(gateCamera = true)
            h.calm = calm
            val destination = LatLng(POSITION.latitude + 0.001, POSITION.longitude)
            h.controller.update(POSITION, 0f, MOVING_SPEED_MPS, 1_000L)
            h.controller.update(destination, 90f, MOVING_SPEED_MPS, 1_000L)
            for (timeMs in 50L..1_200L step 50L) h.animator.renderAt(0f, timeMs)
            assertEquals(destination, h.cameraFrames.last())
            val intermediateTimes = h.cameraFrameTimes.dropLast(1)
            assertTrue(intermediateTimes.zipWithNext().all { (a, b) -> b - a >= if (calm) 500L else 100L })
            assertTrue(h.cameraFrames.size in if (calm) 2..4 else 9..12)
            val count = h.cameraFrames.size
            h.animator.renderAt(0f, 5_000L)
            assertEquals(count, h.cameraFrames.size)
        }
    }

    @Test
    fun warmThermalThrottlesFastPublicationIntervalToTwentyFps() {
        var thermal = ThermalLevel.WARM
        val animator = FakeMarkerAnimator()
        val markers = mutableListOf<FakeMarkerHandle>()
        val controller = MapMarkerMotionController(
            markerFactory = MapMarkerFactory { destination, _ ->
                FakeMarkerHandle().also { it.position = destination; markers += it }
            },
            positionController = positionController(),
            shouldFollowCamera = { false },
            onInitialPosition = { _, _ -> false },
            onCameraFrame = { _, _, _ -> },
            movingSpeedThresholdMps = 1.5f,
            defaultAnimationDurationMs = 950L,
            animatorFactory = MapMarkerAnimatorFactory { duration, onFrame ->
                animator.duration = duration
                animator.attach(onFrame)
                animator
            },
            publicationIntervalMs = { 33L },
            elapsedRealtimeMs = { animator.nowMs },
            thermalLevel = { thermal }
        )
        controller.update(POSITION, 0f, MOVING_SPEED_MPS, 1_000L)
        controller.update(LatLng(40.002, -3.0), 90f, MOVING_SPEED_MPS, 1_000L)
        animator.renderAt(0.01f, 10L)
        val afterFirst = markers.single().positionWrites
        animator.renderAt(0.045f, 45L) // 35ms < 50ms WARM budget -> skipped
        assertEquals(afterFirst, markers.single().positionWrites)
        animator.renderAt(0.060f, 60L) // 50ms >= 50ms WARM budget -> published
        assertEquals(afterFirst + 1, markers.single().positionWrites)
        thermal = ThermalLevel.NORMAL
        animator.renderAt(0.095f, 95L) // 35ms >= 33ms NORMAL budget -> published
        assertEquals(afterFirst + 2, markers.single().positionWrites)
    }

    private class MotionHarness(work: MapWorkHandle? = null, gateCamera: Boolean = false) {
        var calm = false
        var followCamera = true
        var cameraFrameRendered = false
        val cameraFrames = mutableListOf<LatLng>()
        val cameraFrameTimes = mutableListOf<Long>()
        val cameraGate = MapPositionController(80f, 1f, 2f, 2f, 6f, 5f, 100L, 500L, 100L, 2_000L)
        val initialPositions = mutableListOf<LatLng>()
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
            onInitialPosition = { position, _ ->
                initialPositions += position
                followCamera
            },
            onCameraFrame = { position, _, settled ->
                if (!gateCamera || settled || cameraGate.shouldFollowMovingCamera(animator.nowMs, calm, cameraFrames.isNotEmpty())) {
                    if (settled) cameraGate.recordCameraFollowFrame(animator.nowMs)
                    cameraFrameRendered = true
                    cameraFrames += position
                    cameraFrameTimes += animator.nowMs
                }
            },
            movingSpeedThresholdMps = 1.5f,
            defaultAnimationDurationMs = 950L,
            animatorFactory = MapMarkerAnimatorFactory { duration, onFrame ->
                animator.duration = duration
                animator.attach(onFrame)
                animator
            },
            publicationIntervalMs = { if (calm) 200L else 50L },
            elapsedRealtimeMs = { animator.nowMs },
            work = work
        )
    }

    private class FakeMarkerHandle : MapMarkerHandle {
        var removed = false
        var removeCount = 0
        var throwOnRemove = false
        var positionWrites = 0
        var rotationWrites = 0
        var positionReads = 0
        var rotationReads = 0
        val icons = mutableListOf<BitmapDescriptor>()
        override var position: LatLng = POSITION
            get() { positionReads++; return field }
            set(value) { field = value; positionWrites++ }
        override var rotation: Float = 0f
            get() { rotationReads++; return field }
            set(value) { field = value; rotationWrites++ }
        override fun setIcon(icon: BitmapDescriptor) { icons += icon }
        override fun remove() {
            removeCount++
            removed = true
            if (throwOnRemove) throw IllegalStateException("marker remove")
        }
    }

    private class FakeMarkerAnimator : MapMarkerAnimator {
        override var duration: Long = 0L
        override var animationsEnabled = true
        private var onFrame: (Float) -> Unit = {}
        var startCount = 0
        var cancelCount = 0
        var released = false
        var throwOnCancel = false
        var throwOnRelease = false
        fun attach(onFrame: (Float) -> Unit) {
            this.onFrame = onFrame
        }

        var nowMs = 0L
        private var startedAtMs = 0L
        fun render(fraction: Float) = renderAt(fraction, startedAtMs + (fraction * duration).toLong())
        fun renderAt(fraction: Float, timeMs: Long) {
            nowMs = timeMs
            onFrame(fraction)
        }
        override fun start() { startCount++; startedAtMs = nowMs }
        override fun cancel() {
            cancelCount++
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
