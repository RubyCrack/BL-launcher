package com.ruben.launcherruby.features.music

import android.support.v4.media.session.PlaybackStateCompat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTransportControllerTest {
    @Test fun rapidTogglesDispatchPauseThenPlay() {
        val backend = FakeBackend()
        val controller = controller(backend)
        var displayed = true
        repeat(2) { controller.togglePlayPause { displayed = !displayed; displayed } }
        assertEquals(listOf(false, true), backend.playbackTargets)
        assertTrue(displayed)
    }

    @Test
    fun nativeRadioNext_usesOemSeekAndThrottlesRepeatedTap() {
        val backend = FakeBackend()
        var nowMs = 1_000L
        val controller = controller(backend) { nowMs }

        controller.next(isRadioActive = true, isNativeRadio = true, radioUsesSkip = false)
        nowMs = 1_001L
        controller.next(isRadioActive = true, isNativeRadio = true, radioUsesSkip = false)
        nowMs = 1_250L
        controller.next(isRadioActive = true, isNativeRadio = true, radioUsesSkip = false)

        assertEquals(listOf(true, true), backend.nativeRadioSeeks)
        assertEquals(0, backend.nextCalls)
    }

    @Test
    fun negativeClockDelta_resetsActionThrottle() {
        val backend = FakeBackend()
        var nowMs = 5_000L
        val controller = controller(backend) { nowMs }

        controller.next(isRadioActive = false, isNativeRadio = false, radioUsesSkip = false)
        nowMs = 4_999L
        controller.previous(isRadioActive = false, isNativeRadio = false, radioUsesSkip = false)
        nowMs = 5_100L
        controller.next(isRadioActive = false, isNativeRadio = false, radioUsesSkip = false)

        assertEquals(1, backend.nextCalls)
        assertEquals(1, backend.previousCalls)
    }

    @Test
    fun thirdPartyRadioNext_usesSessionSkip() {
        val backend = FakeBackend()
        val controller = controller(backend)

        controller.next(isRadioActive = true, isNativeRadio = false, radioUsesSkip = true)

        assertEquals(1, backend.nextCalls)
        assertTrue(backend.nativeRadioSeeks.isEmpty())
    }

    @Test
    fun dispatchSeek_clampsPositionAndRequestsRefresh() = runTest {
        val backend = FakeBackend(supportsSeek = true)
        val controller = controller(backend)

        val command = checkNotNull(controller.prepareSeek(75_000L, 60_000L, ignoreDuration = false))
        assertTrue(backend.seekPositions.isEmpty())
        val accepted = controller.dispatchSeek(command) { it() }

        assertTrue(accepted)
        assertEquals(listOf(60_000L), backend.seekPositions)
        assertEquals(1, backend.refreshCalls)
    }

    @Test
    fun prepareSeek_rejectsUnsupportedOrIgnoredDuration() {
        val unsupported = controller(FakeBackend(supportsSeek = false))
        val ignored = controller(FakeBackend(supportsSeek = true))

        assertNull(unsupported.prepareSeek(5_000L, 60_000L, ignoreDuration = false))
        assertNull(ignored.prepareSeek(5_000L, 60_000L, ignoreDuration = true))
    }

    @Test fun rejectedSendCannotStartSeekFeedbackOrRequestRefresh() = runTest {
        val backend = FakeBackend(supportsSeek = true).apply { seekAccepted = false }
        val controller = controller(backend)
        val command = checkNotNull(controller.prepareSeek(5_000L, 60_000L, ignoreDuration = false))
        assertFalse(controller.dispatchSeek(command) { it() })
        assertEquals(listOf(5_000L), backend.seekPositions)
        assertEquals(0, backend.refreshCalls)
    }

    @Test
    fun cycleRepeat_preservesNoneAllOneSequence() {
        val backend = FakeBackend(repeatMode = PlaybackStateCompat.REPEAT_MODE_NONE)
        val controller = controller(backend)

        controller.cycleRepeat()
        backend.repeatMode = backend.repeatChanges.last()
        controller.cycleRepeat()
        backend.repeatMode = backend.repeatChanges.last()
        controller.cycleRepeat()

        assertEquals(
            listOf(
                PlaybackStateCompat.REPEAT_MODE_ALL,
                PlaybackStateCompat.REPEAT_MODE_ONE,
                PlaybackStateCompat.REPEAT_MODE_NONE
            ),
            backend.repeatChanges
        )
    }

    private fun controller(
        backend: FakeBackend,
        nowMs: () -> Long = { 1_000L }
    ) = MusicTransportController(backend, actionMinIntervalMs = 250L, nowMs = nowMs)

    private class FakeBackend(
        override var supportsSeek: Boolean? = true,
        override var repeatMode: Int? = PlaybackStateCompat.REPEAT_MODE_NONE
    ) : MusicTransportController.Backend {
        override var shuffleMode: Int? = PlaybackStateCompat.SHUFFLE_MODE_NONE
        var nextCalls = 0
        var previousCalls = 0
        var refreshCalls = 0
        var seekAccepted = true
        val nativeRadioSeeks = mutableListOf<Boolean>()
        val seekPositions = mutableListOf<Long>()
        val repeatChanges = mutableListOf<Int>()
        val playbackTargets = mutableListOf<Boolean>()

        override fun togglePlayPause(targetPlaying: () -> Boolean): Boolean {
            playbackTargets += targetPlaying()
            return true
        }
        override fun skipToNext() { nextCalls++ }
        override fun skipToPrevious() { previousCalls++ }
        override fun setShuffleMode(mode: Int) { shuffleMode = mode }
        override fun setRepeatMode(mode: Int) { repeatChanges += mode }
        override fun seekCommand(positionMs: Long): () -> Boolean = {
            seekPositions += positionMs
            seekAccepted
        }
        override fun seekNativeRadio(forward: Boolean) { nativeRadioSeeks += forward }
        override fun requestRefresh() { refreshCalls++ }
    }
}
