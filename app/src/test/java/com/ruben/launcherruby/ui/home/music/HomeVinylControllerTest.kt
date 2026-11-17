package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.music.MusicManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeVinylControllerTest {
    @Test
    fun pausedFramesDoNotExtendTheOriginalEndHoldDeadline() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        fake.nowMs = 9_600L
        fake.state = fake.state.copy(reproduciendo = false)
        controller.onMusicStateChanged(fake.state)

        repeat(120) {
            fake.nowMs += 50L
            fake.runLatestFrame()
        }

        assertTrue(fake.spinStopped)
    }

    @Test
    fun firstCoverWithoutEndAccelerationDoesNotStartAHandoff() {
        val fake = FakeVinylPort().apply {
            state = playingState(duration = 60_000L)
            nowMs = 5_000L
            timestampMs = nowMs
        }
        val controller = controller(fake)
        controller.onResume()

        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        assertTrue(fake.handoffCallbacks.isEmpty())
    }

    @Test
    fun artworkRefreshKeepsTheAngleAndDoesNotRenewTheHandoff() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        val angle = fake.card.rotation
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        fake.state = playingState(duration = 60_000L)
        fake.timestampMs = fake.nowMs
        fake.nowMs += 500L

        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = false)

        assertEquals(angle, fake.card.rotation, 0f)
        assertEquals(1, fake.spinStarts)
        assertEquals(1, fake.handoffCallbacks.size)
    }

    @Test
    fun reducedMotionKeepsTheVinylCircularWithoutStartingRotation() {
        val fake = FakeVinylPort().apply { motionAllowed = false }
        val controller = controller(fake)

        controller.onResume()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        assertEquals(100f, fake.card.radius)
        assertEquals(0, fake.spinStarts)
        assertTrue(fake.handoffCallbacks.isEmpty())
    }

    @Test
    fun initiallyHotVinylKeepsItsShapeWithoutStartingRotation() {
        val fake = FakeVinylPort()
        val controller = controller(fake)

        controller.setThermalLevel(ThermalLevel.HOT)
        controller.onResume()

        assertEquals(100f, fake.card.radius)
        assertEquals(0, fake.spinStarts)
    }

    @Test
    fun normalCadenceUsesTwentyFramesPerSecondWithoutChangingRotationSpeed() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 60_000L) }
        controller(fake).onResume()
        assertEquals(50L, fake.spinCallbacks.single().invoke())
        repeat(100) {
            fake.nowMs += 50L
            assertEquals(50L, fake.spinCallbacks.single().invoke())
        }
        assertEquals(100f, fake.card.rotation, 0.001f)
    }

    @Test
    fun schedulingOverheadDoesNotSlowTheVinylButLongStallsStayBounded() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 60_000L) }
        controller(fake).onResume()
        fake.nowMs += 55L
        fake.runLatestFrame()
        assertEquals(1.1f, fake.card.rotation, 0.0001f)
        fake.nowMs += 1_000L
        fake.runLatestFrame()
        assertEquals(3.1f, fake.card.rotation, 0.0001f)
    }

    @Test
    fun hidingTargetCancelsSpinAndHandoffAndShowingReplaysState() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        val staleFrame = fake.spinCallbacks.single()
        val rotation = fake.card.rotation

        fake.setRenderingVisible(false)

        assertTrue(fake.latestSpinWork.cancelled)
        assertTrue(fake.latestHandoffWork.cancelled)
        assertTrue(fake.spinStopped)
        assertEquals(null, staleFrame())
        assertEquals(rotation, fake.card.rotation)
        fake.setRenderingVisible(true)
        assertEquals(2, fake.spinStarts)
        assertFalse(fake.spinStopped)
    }

    @Test
    fun initiallyHiddenTargetWaitsForShowAndPausedObserverCannotRestart() {
        val fake = FakeVinylPort().apply { card.isRenderingVisible = false }
        val controller = controller(fake)
        controller.onResume()
        assertEquals(0, fake.spinStarts)
        fake.setRenderingVisible(true)
        assertEquals(1, fake.spinStarts)
        val lateVisibility = fake.visibilityCallback!!
        controller.onPause()
        assertTrue(fake.visibilityWork!!.cancelled)
        lateVisibility(true)
        assertEquals(1, fake.spinStarts)
        controller.onDestroy()
        lateVisibility(true)
        assertEquals(1, fake.spinStarts)
    }

    @Test
    fun detachedCallbackStopsBeforePlatformAttachmentFlagClears() {
        val fake = FakeVinylPort()
        controller(fake).onResume()
        fake.visibilityCallback!!(false)
        assertTrue(fake.latestSpinWork.cancelled)
        assertTrue(fake.spinStopped)
    }

    @Test
    fun hiddenTargetStopsOnFrameEvenWithoutVisibilityNotification() {
        val fake = FakeVinylPort()
        controller(fake).onResume()
        fake.card.isRenderingVisible = false
        fake.runLatestFrame()
        assertTrue(fake.spinStopped)
    }

    @Test
    fun initialMusicAndArtworkEventsAreDeniedUntilResume() {
        val fake = FakeVinylPort()
        val controller = controller(fake)

        controller.onMusicStateChanged(playingState())
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        assertEquals(0, fake.spinStarts)
        assertTrue(fake.handoffCallbacks.isEmpty())
    }

    @Test
    fun pauseClosesEligibilityBeforeLateMusicAndArtworkCannotStartWork() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        assertEquals(1, fake.spinStarts)

        controller.onPause()
        controller.onMusicStateChanged(playingState())
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        assertEquals(1, fake.spinStarts)
        assertTrue(fake.spinStopped)
        assertTrue(fake.handoffCallbacks.isEmpty())
    }

    @Test
    fun reverseAndSpeedSuppressionCancelSpinAndHandoffImmediately() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        assertEquals(1, fake.handoffCallbacks.size)

        fake.motionAllowed = false
        controller.onMotionPolicyChanged()

        assertTrue(fake.latestSpinWork.cancelled)
        assertTrue(fake.latestHandoffWork.cancelled)
        assertTrue(fake.spinStopped)
    }

    @Test
    fun reverseExitWhilePausedDoesNotRestartUntilSuccessfulResume() {
        val fake = FakeVinylPort().apply { motionAllowed = false }
        val controller = controller(fake)
        controller.onResume()
        controller.onPause()
        fake.motionAllowed = true

        controller.onMotionPolicyChanged()

        assertEquals(0, fake.spinStarts)
        controller.onResume()
        assertEquals(1, fake.spinStarts)
    }

    @Test
    fun resumeReplaysCurrentMusicWithoutAnotherEmission() {
        val fake = FakeVinylPort()
        val controller = controller(fake)

        controller.onResume()

        assertEquals(1, fake.spinStarts)
    }

    @Test
    fun disablingVinylWhilePausedResetsStaticGeometry() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        fake.card.rotation = 73f
        controller.onPause()
        fake.vinylEnabled = false

        controller.onPreferenceChanged()

        assertEquals(0f, fake.card.rotation)
        assertEquals(24f, fake.card.radius)
    }

    @Test
    fun hotThermalStateCancelsBothKindsOfWork() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        controller.setThermalLevel(ThermalLevel.HOT)

        assertTrue(fake.latestSpinWork.cancelled)
        assertTrue(fake.latestHandoffWork.cancelled)
        assertTrue(fake.spinStopped)
    }

    @Test
    fun destroyIsTerminalAndStaleFrameOrHandoffCannotTouchTheCard() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        val rotationAtDestroy = fake.card.rotation
        val staleFrame = fake.spinCallbacks.single()
        val staleHandoff = fake.handoffCallbacks.single()

        controller.onDestroy()
        staleFrame.invoke()
        staleHandoff.invoke()
        controller.onResume()
        controller.onMusicStateChanged(playingState())

        assertEquals(rotationAtDestroy, fake.card.rotation)
        assertEquals(1, fake.spinStarts)
        assertTrue(fake.spinStopped)
    }

    @Test
    fun absentCardNeverSchedulesTheSpinLoop() {
        val fake = FakeVinylPort().apply { availableCard = null }

        controller(fake).onResume()

        assertEquals(0, fake.spinStarts)
    }

    @Test
    fun unavailableHostCannotStartTheLoopAfterResume() {
        val fake = FakeVinylPort().apply { hostAvailable = false }

        controller(fake).onResume()

        assertEquals(0, fake.spinStarts)
        assertTrue(fake.spinStopped)
    }

    @Test
    fun frameLoopStopsWhenMotionBecomesUnsafeWithoutANotification() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        fake.motionAllowed = false

        fake.runLatestFrame()

        assertTrue(fake.spinStopped)
    }

    @Test
    fun synchronousSpinCompletionCannotRemainAssigned() {
        val fake = FakeVinylPort().apply { finishSpinSynchronously = true }

        controller(fake).onResume()

        assertEquals(1, fake.spinStarts)
        assertTrue(fake.spinStopped)
        assertTrue(fake.latestSpinWork.cancelled)
    }

    @Test
    fun staleWorkFromThePreviousResumeCannotAlterANewSpinSession() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        val staleFrame = fake.spinCallbacks.single()
        val staleHandoff = fake.handoffCallbacks.single()

        controller.onPause()
        controller.onResume()
        val newRotation = fake.card.rotation
        fake.nowMs += 50L
        staleFrame.invoke()
        staleHandoff.invoke()
        fake.spinWorks.first().complete()

        assertEquals(2, fake.spinStarts)
        assertEquals(newRotation, fake.card.rotation)
        assertFalse(fake.spinStopped)
    }

    @Test
    fun allowedFrameKeepsNormalHoldAndSpeedSmoothing() {
        val fake = FakeVinylPort().apply {
            state = playingState(duration = 10_000L)
            nowMs = 9_500L
        }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_550L

        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        assertTrue(fake.card.rotation > 1f)
        assertEquals(1, fake.handoffCallbacks.size)
        assertEquals(3_000L, fake.latestHandoffDelayMs)
    }

    @Test
    fun synchronousHandoffCompletionIsNotRetained() {
        val fake = FakeVinylPort().apply {
            state = playingState(duration = 10_000L)
            finishHandoffSynchronously = true
        }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()

        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        assertTrue(fake.latestHandoffWork.cancelled)
    }

    @Test
    fun oldHandoffCannotChangeTheSpeedOfANewArtworkTransition() {
        fun nextRotation(deliverStale: Boolean): Float {
            val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
            val controller = controller(fake)
            controller.onResume()
            fake.nowMs = 9_500L
            fake.runLatestFrame()
            controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
            val oldExpiry = fake.handoffCallbacks.single()
            controller.onPause()
            fake.state = playingState(duration = 60_000L)
            fake.timestampMs = fake.nowMs
            controller.onResume()
            controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
            if (deliverStale) oldExpiry()
            fake.nowMs += 50L
            fake.runLatestFrame()
            return fake.card.rotation
        }
        assertEquals(nextRotation(false), nextRotation(true), 0.0001f)
    }

    @Test
    fun unsafeFrameCancelsPendingHandoffAsWellAsSpin() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        fake.motionAllowed = false

        fake.runLatestFrame()

        assertTrue(fake.latestHandoffWork.cancelled)
        assertTrue(fake.spinStopped)
    }

    @Test
    fun resumedFirstFrameUsesFreshTimestampAndWarmBudget() {
        val fake = FakeVinylPort().apply { nowMs = 100_000L; timestampMs = nowMs }
        val controller = controller(fake)
        controller.setThermalLevel(ThermalLevel.WARM)
        controller.onResume()
        assertEquals(50L, fake.spinCallbacks.last().invoke())
        assertEquals(0f, fake.card.rotation)
        controller.onPause()
        fake.nowMs += 10_000L
        controller.onResume()
        fake.spinCallbacks.last().invoke()
        assertEquals(0f, fake.card.rotation)
    }

    @Test
    fun steadyPlaybackAdvancesLinearly() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 60_000L) }
        val controller = controller(fake)
        controller.onResume()
        repeat(5) {
            fake.nowMs += 50L
            fake.spinCallbacks.last().invoke()
        }
        assertEquals(5f, fake.card.rotation, 0.001f)
    }

    @Test fun playbackSpeedAndSourceTimestampControlEndAcceleration() {
        val fake = FakeVinylPort().apply {
            nowMs = 10_000L
            timestampMs = nowMs
            state = playingState(20_000L).copy(posicion = 1_000L, positionUpdatedAtMs = 1_000L, playbackSpeed = 2f)
        }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs += 50L
        fake.runLatestFrame()
        assertTrue(fake.card.rotation > 1f)
    }

    @Test fun missingArtworkStopsAndLaterArtworkRestartsPlayback() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        fake.card.rotation = 45f
        controller.onNewAlbumArt(hasBitmap = false, isNewTrack = false)
        assertTrue(fake.spinStopped)
        assertEquals(0f, fake.card.rotation, 0f)
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = false)
        assertFalse(fake.spinStopped)
    }

    private fun controller(fake: FakeVinylPort) = HomeVinylController(
        port = fake,
        vinylEnabled = { fake.vinylEnabled },
        stateProvider = { fake.state },
        timestampProvider = { fake.timestampMs },
        isHostAvailable = { fake.hostAvailable },
        motionAllowed = { fake.motionAllowed },
        nowMs = { fake.nowMs }
    ).also { it.onNewAlbumArt(hasBitmap = true, isNewTrack = false) }

    private fun playingState(duration: Long = 20_000L) = MusicManager.MusicState(
        reproduciendo = true,
        duracion = duration,
        posicion = 0L,
        playbackStatus = com.ruben.launcherruby.features.music.policy.PlaybackStatus.PLAYING,
        playbackSpeed = 1f
    )

    private class FakeVinylPort : HomeVinylPort {
        var card = FakeCard()
        var availableCard: HomeVinylCard? = card
        var state = MusicManager.MusicState(reproduciendo = true, duracion = 20_000L, playbackStatus = com.ruben.launcherruby.features.music.policy.PlaybackStatus.PLAYING, playbackSpeed = 1f)
        var timestampMs = 0L
        var nowMs = 0L
        var hostAvailable = true
        var motionAllowed = true
        var vinylEnabled = true
        var spinStarts = 0
        var finishSpinSynchronously = false
        var finishHandoffSynchronously = false
        var latestHandoffDelayMs = 0L
        val spinCallbacks = mutableListOf<() -> Long?>()
        val handoffCallbacks = mutableListOf<() -> Unit>()
        val spinWorks = mutableListOf<FakeWork>()
        val handoffWorks = mutableListOf<FakeWork>()
        val latestSpinWork get() = spinWorks.last()
        val latestHandoffWork get() = handoffWorks.last()
        val spinStopped get() = spinWorks.none { !it.cancelled && !it.completed }

        var visibilityCallback: ((Boolean) -> Unit)? = null
        var visibilityWork: FakeWork? = null
        override fun observeRenderingVisibility(onChanged: (Boolean) -> Unit): HomeVinylWork {
            visibilityCallback = onChanged
            return FakeWork {}.also { visibilityWork = it }
        }
        fun setRenderingVisible(visible: Boolean) {
            card.isRenderingVisible = visible
            visibilityCallback?.invoke(visible)
        }

        override fun card(): HomeVinylCard? = availableCard

        override fun startSpin(onFrame: () -> Long?, onFinished: () -> Unit): HomeVinylWork {
            spinStarts++
            spinCallbacks += onFrame
            return FakeWork(onFinished).also {
                spinWorks += it
                if (finishSpinSynchronously) it.complete()
            }
        }

        override fun scheduleHandoff(delayMs: Long, onExpired: () -> Unit): HomeVinylWork {
            latestHandoffDelayMs = delayMs
            handoffCallbacks += onExpired
            return FakeWork {}.also {
                handoffWorks += it
                if (finishHandoffSynchronously) onExpired()
            }
        }

        fun runLatestFrame() {
            if (spinCallbacks.last().invoke() == null) latestSpinWork.complete()
        }
    }

    private class FakeCard : HomeVinylCard {
        override var isRenderingVisible: Boolean = true
        var radius: Float = 0f
        override fun setCircularRadius() { radius = 100f }
        override var rotation: Float = 0f
        override fun setRectangularRadius() {
            radius = 24f
        }
    }

    private class FakeWork(private val finished: () -> Unit) : HomeVinylWork {
        var cancelled = false
        var completed = false
        override fun cancel() {
            cancelled = true
            finished()
        }
        fun complete() { completed = true; finished() }
    }
}
