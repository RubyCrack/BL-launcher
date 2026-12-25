package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.music.MusicManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeVinylControllerTest {

    @Test
    fun reducedMotionKeepsTheVinylCircularWithoutStartingRotation() {
        val fake = FakeVinylPort().apply { motionAllowed = false }
        val controller = controller(fake)

        controller.onResume()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        assertEquals(100f, fake.card.radius)
        assertEquals(0, fake.spinStarts)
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
    fun hidingTargetCancelsSpinAndShowingReplaysState() {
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
    }

    @Test
    fun reverseAndSpeedSuppressionCancelSpinImmediately() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        fake.motionAllowed = false
        controller.onMotionPolicyChanged()

        assertTrue(fake.latestSpinWork.cancelled)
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
    fun hotThermalStateCancelsSpin() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)

        controller.setThermalLevel(ThermalLevel.HOT)

        assertTrue(fake.latestSpinWork.cancelled)
        assertTrue(fake.spinStopped)
    }

    @Test
    fun destroyIsTerminalAndStaleFrameCannotTouchTheCard() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        val rotationAtDestroy = fake.card.rotation
        val staleFrame = fake.spinCallbacks.single()

        controller.onDestroy()
        staleFrame.invoke()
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

        controller.onPause()
        controller.onResume()
        val newRotation = fake.card.rotation
        fake.nowMs += 50L
        staleFrame.invoke()
        fake.spinWorks.first().complete()

        assertEquals(2, fake.spinStarts)
        assertEquals(newRotation, fake.card.rotation)
        assertFalse(fake.spinStopped)
    }

    @Test
    fun unsafeFrameStopsSpin() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 10_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 9_500L
        fake.runLatestFrame()
        controller.onNewAlbumArt(hasBitmap = true, isNewTrack = true)
        fake.motionAllowed = false

        fake.runLatestFrame()

        assertTrue(fake.spinStopped)
    }

    @Test
    fun resumedFirstFrameUsesFreshTimestampAndWarmBudget() {
        val fake = FakeVinylPort().apply { nowMs = 100_000L }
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

    @Test fun handoffPulseRisesAndReturnsAtExpectedTimes() {
        val fake = FakeVinylPort().apply { state = playingState(300_000L) }
        val controller = controller(fake)
        controller.onResume()
        fake.nowMs = 999L
        fake.runLatestFrame()
        fake.nowMs = 1_000L
        controller.onNewAlbumArt(true, true)
        fun speedAt(time: Long): Float {
            val sample = time.coerceAtLeast(1L)
            fake.nowMs = 1_000L + sample - 1
            fake.runLatestFrame()
            val before = fake.card.rotation
            fake.nowMs = 1_000L + sample
            fake.runLatestFrame()
            return (fake.card.rotation - before) / 0.02f
        }
        assertEquals(1f, speedAt(0), 0.01f)
        assertEquals(1.5f, speedAt(150), 0.01f)
        assertEquals(2f, speedAt(300), 0.01f)
        assertEquals(1.5f, speedAt(650), 0.01f)
        assertEquals(1f, speedAt(1000), 0.01f)
    }

    @Test fun repeatedHandoffStartsAtCurrentSpeedWithoutRestartingLoop() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        controller.onNewAlbumArt(true, true)
        fake.nowMs = 150
        controller.onNewAlbumArt(true, true)
        fake.nowMs = 151
        fake.runLatestFrame()
        val before = fake.card.rotation
        fake.nowMs = 152
        fake.runLatestFrame()
        assertEquals(1.5f, (fake.card.rotation - before) / 0.02f, 0.02f)
        assertEquals(1, fake.spinStarts)
    }

    @Test fun repeatedHandoffDuringReturnKeepsCurrentSpeed() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        controller.onNewAlbumArt(true, true)
        fake.nowMs = 650L
        controller.onNewAlbumArt(true, true)
        fake.runLatestFrame()
        val before = fake.card.rotation
        fake.nowMs++
        fake.runLatestFrame()
        assertEquals(1.5f, (fake.card.rotation - before) / 0.02f, 0.02f)
        assertEquals(1, fake.spinStarts)
    }

    @Test fun sameTrackRefreshDoesNotExtendPulse() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        controller.onNewAlbumArt(true, true)
        fake.nowMs = 650L
        controller.onNewAlbumArt(true, false)
        fake.nowMs = 999L
        fake.runLatestFrame()
        val before = fake.card.rotation
        fake.nowMs = 1000L
        fake.runLatestFrame()
        assertEquals(1f, (fake.card.rotation - before) / 0.02f, 0.01f)
    }

    @Test fun sameInstantDoesNotAdvanceTheEqualizerTwice() {
        val fake = FakeVinylPort()
        var ticks = 0
        val vinyl = HomeVinylController(fake, { true }, { fake.state }, { true },
            nowMs = { fake.nowMs }, onSpinFrame = { ticks++ })
        vinyl.onNewAlbumArt(true, false)
        vinyl.onResume()
        fake.runLatestFrame()
        assertEquals(0, ticks)
        fake.nowMs += 50
        repeat(2) { fake.runLatestFrame() }
        assertEquals(1, ticks)
        assertEquals(1f, fake.card.rotation, 0.001f)
    }

    @Test fun playbackPauseCancelsPulseAndResumesAtBaseSpeed() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onResume()
        controller.onNewAlbumArt(true, true)
        fake.nowMs = 150
        fake.state = fake.state.copy(reproduciendo = false)
        controller.onMusicStateChanged(fake.state)
        assertTrue(fake.spinStopped)
        fake.state = playingState()
        controller.onMusicStateChanged(fake.state)
        fake.nowMs += 50
        fake.runLatestFrame()
        assertEquals(1f, fake.card.rotation, 0.001f)
    }

    @Test fun firstCoverAndPlaceholderRecoveryDoNotPulse() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        controller.onNewAlbumArt(false, false)
        controller.onResume()
        controller.onNewAlbumArt(true, true)
        fake.nowMs += 50
        fake.runLatestFrame()
        assertEquals(1f, fake.card.rotation, 0.001f)
    }

    @Test fun transitionDurationRequiresEligibleExistingArtwork() {
        val fake = FakeVinylPort()
        val controller = controller(fake)
        assertEquals(350L, controller.artworkTransitionDurationMs)
        controller.onResume()
        assertEquals(600L, controller.artworkTransitionDurationMs)
        fake.state = fake.state.copy(reproduciendo = false)
        assertEquals(350L, controller.artworkTransitionDurationMs)
        fake.state = playingState()
        controller.onNewAlbumArt(false, false)
        assertEquals(350L, controller.artworkTransitionDurationMs)
        controller.onNewAlbumArt(true, false)
        assertEquals(600L, controller.artworkTransitionDurationMs)
        fake.motionAllowed = false
        assertEquals(350L, controller.artworkTransitionDurationMs)
        fake.motionAllowed = true
        fake.card.isRenderingVisible = false
        assertEquals(350L, controller.artworkTransitionDurationMs)
    }

    @Test fun spinningStateNotifiesOncePerTransitionIncludingNaturalCompletion() {
        val fake = FakeVinylPort()
        val transitions = mutableListOf<Boolean>()
        lateinit var vinyl: HomeVinylController
        vinyl = controller(fake) { transitions += vinyl.isSpinning }

        vinyl.onResume()
        val retired = fake.latestSpinWork
        vinyl.onPause()
        vinyl.onResume()
        retired.complete()
        fake.state = fake.state.copy(reproduciendo = false)
        fake.runLatestFrame()
        vinyl.onDestroy()

        assertEquals(listOf(true, false, true, false), transitions)
    }

    private fun controller(fake: FakeVinylPort, onSpinningChanged: (() -> Unit)? = null) = HomeVinylController(
        port = fake,
        vinylEnabled = { fake.vinylEnabled },
        stateProvider = { fake.state },
        isHostAvailable = { fake.hostAvailable },
        motionAllowed = { fake.motionAllowed },
        nowMs = { fake.nowMs },
        onSpinningChanged = onSpinningChanged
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
        var nowMs = 0L
        var hostAvailable = true
        var motionAllowed = true
        var vinylEnabled = true
        var spinStarts = 0
        var finishSpinSynchronously = false
        val spinCallbacks = mutableListOf<() -> Long?>()
        val spinWorks = mutableListOf<FakeWork>()
        val latestSpinWork get() = spinWorks.last()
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

        fun runLatestFrame() {
            if (spinCallbacks.last().invoke() == null) latestSpinWork.complete()
        }

        var clearCalled = false
        override fun clear() {
            clearCalled = true
        }
    }

    @Test
    fun destroyCallsPortClear() {
        val fake = FakeVinylPort().apply { state = playingState(duration = 60_000L) }
        val controller = controller(fake)

        controller.onResume()
        assertFalse(fake.clearCalled)

        controller.onDestroy()
        assertTrue(fake.clearCalled)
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
