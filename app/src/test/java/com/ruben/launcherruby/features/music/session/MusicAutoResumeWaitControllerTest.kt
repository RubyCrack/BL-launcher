package com.ruben.launcherruby.features.music.session

import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test

class MusicAutoResumeWaitControllerTest {
    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.addLast(block) }
        fun drain() {
            var steps = 0
            while (queue.isNotEmpty()) {
                check(++steps < 100) { "Unexpected unbounded polling" }
                queue.removeFirst().run()
            }
        }
    }
    private class Fixture {
        val dispatcher = QueuedDispatcher()
        var scope = CoroutineScope(SupervisorJob() + dispatcher)
        var now = 0L
        var selectedPackage: String? = SPOTIFY
        var playing = false
        var playAllowed = true
        var evaluations = 0
        var plays = 0
        val ready = mutableListOf<String>()
        val diagnostics = mutableListOf<String>()
        val delays = mutableListOf<Long>()
        val pulse = Channel<Unit>(Channel.UNLIMITED)
        val decisions = MusicAutoResumeController(
            MusicAutoResumeCoordinator(30_000L, 3_000L, 5), { now }, { null }, ready::add,
            diagnostics::add, 60_000L
        )
        val wait = MusicAutoResumeWaitController(decisions, { scope }, {
            evaluations++
            selectedPackage?.let { MusicAutoResumeSession(it, playing, playAllowed, false) { plays++ } }
        }, dispatcher, {
            delays += it
            pulse.receive()
        })
        fun mark(packageName: String = SPOTIFY) { decisions.mark(packageName); wait.ensureRunning() }
        fun tick(time: Long) { now = time; pulse.trySend(Unit); dispatcher.drain() }
    }

    @Test fun repeatedEnsureKeepsOneLoopWithExistingOneSecondCadenceAndRetryLimit() {
        val f = Fixture()
        try {
            f.mark()
            repeat(3) { f.wait.ensureRunning() }
            f.dispatcher.drain()
            assertEquals(1, f.evaluations)
            assertEquals(1, f.plays)
            for (time in 1_000L..14_000L step 1_000L) f.tick(time)
            assertEquals(15, f.evaluations)
            assertEquals(5, f.plays)
            assertTrue(f.delays.all { it == 1_000L })
        } finally { f.wait.clear(); f.scope.cancel(); f.dispatcher.drain() }
    }

    @Test fun confirmationEndsPollingAndNotifiesOnce() {
        val f = Fixture()
        f.mark()
        f.dispatcher.drain()
        f.playing = true
        f.tick(1_000L)
        assertEquals(listOf(SPOTIFY), f.ready)
        assertFalse(f.decisions.hasPendingRequests())
        val evaluations = f.evaluations
        f.tick(2_000L)
        f.wait.ensureRunning()
        f.dispatcher.drain()
        assertEquals(evaluations, f.evaluations)
        f.scope.cancel()
    }

    @Test fun manualCancellationPreventsQueuedWakeAndLatePlaybackConfirmation() {
        val f = Fixture()
        f.mark()
        f.dispatcher.drain()
        f.wait.cancel(SPOTIFY, "manual_cancel")
        f.playing = true
        f.tick(1_000L)
        assertTrue(f.ready.isEmpty())
        assertEquals(1, f.evaluations)
        assertEquals(1, f.plays)
        assertTrue(f.diagnostics.single().contains("reason=manual_cancel"))
        f.scope.cancel()
    }

    @Test fun cancellingOnePackageKeepsOtherPendingRequestAlive() {
        val f = Fixture()
        f.mark()
        f.mark(RADIO)
        f.dispatcher.drain()
        f.wait.cancel(SPOTIFY, "manual_cancel")
        f.selectedPackage = RADIO
        f.playing = true
        f.tick(1_000L)
        assertEquals(listOf(RADIO), f.ready)
        assertFalse(f.decisions.hasPendingRequests())
        f.scope.cancel()
    }

    @Test fun nativeRadioDiscardStopsLastWaitWithoutCancellationDiagnostic() {
        val f = Fixture()
        f.mark(RADIO)
        f.selectedPackage = null
        f.dispatcher.drain()
        f.wait.discard(RADIO)
        f.tick(1_000L)
        assertEquals(1, f.evaluations)
        assertTrue(f.ready.isEmpty())
        assertTrue(f.diagnostics.isEmpty())
        f.scope.cancel()
    }

    @Test fun missingSessionExpiresAtExistingDeadlineAndStopsLoop() {
        val f = Fixture()
        f.selectedPackage = null
        f.mark()
        f.dispatcher.drain()
        f.tick(29_999L)
        assertTrue(f.decisions.hasPendingRequests())
        f.tick(30_000L)
        assertFalse(f.decisions.hasPendingRequests())
        assertTrue(f.diagnostics.single().contains("reason=expired"))
        assertEquals(0, f.plays)
        val evaluations = f.evaluations
        f.tick(31_000L)
        assertEquals(evaluations, f.evaluations)
        f.scope.cancel()
    }

    @Test fun clearAndRestartUsesNewManagerScopeRatherThanCancelledOldScope() {
        val f = Fixture()
        f.mark()
        f.dispatcher.drain()
        f.wait.clear()
        f.scope.cancel()
        f.dispatcher.drain()
        assertFalse(f.decisions.hasPendingRequests())
        f.scope = CoroutineScope(SupervisorJob() + f.dispatcher)
        f.now = 10_000L
        f.playing = true
        f.mark()
        f.dispatcher.drain()
        assertEquals(listOf(SPOTIFY), f.ready)
        assertEquals(2, f.evaluations)
        assertEquals(1, f.plays)
        f.scope.cancel()
    }

    @Test fun parentScopeCancellationAndClearPreventAnyNewSessionRead() {
        val f = Fixture()
        f.mark()
        f.scope.cancel()
        f.dispatcher.drain()
        f.wait.clear()
        f.tick(30_000L)
        assertEquals(0, f.evaluations)
        assertEquals(0, f.plays)
        assertTrue(f.ready.isEmpty())
        assertFalse(f.decisions.hasPendingRequests())
    }

    @Test fun disallowedPlaybackNeverDispatchesPlayWhileStillWaitingForReadiness() {
        val f = Fixture()
        f.playAllowed = false
        f.mark()
        f.dispatcher.drain()
        f.tick(3_000L)
        assertEquals(0, f.plays)
        assertTrue(f.decisions.hasPendingRequests())
        f.playing = true
        f.tick(4_000L)
        assertEquals(listOf(SPOTIFY), f.ready)
        f.scope.cancel()
    }

    private companion object {
        const val SPOTIFY = "com.spotify.music"
        const val RADIO = "com.ilv.vradio"
    }
}
