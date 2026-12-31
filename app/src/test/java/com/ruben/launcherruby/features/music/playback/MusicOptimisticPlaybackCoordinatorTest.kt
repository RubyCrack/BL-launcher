package com.ruben.launcherruby.features.music.playback

import java.io.Closeable
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import org.junit.Assert.*
import org.junit.Test

class MusicOptimisticPlaybackCoordinatorTest {
    @Test fun acceptedPauseIsImmediateAndRollsBackAfterTheExistingWindowAndMargin() = Fixture().use { f ->
        f.toggle()
        assertEquals(listOf(false), f.targets)
        assertEquals(listOf(false), f.emissions)
        f.dispatcher.drain()
        assertEquals(listOf(1_550L), f.delays)
        f.wakeAfter(1_550L)
        assertTrue(f.displayed)
        assertEquals(listOf(false, true), f.emissions)
    }

    @Test fun repeatedRadioSurfaceTapsNeverDispatchPauseWhilePlayIsPending() = Fixture().use { f ->
        f.publish(false)
        repeat(2) { f.coordinator.resumeOnly { target -> f.targets += target(); true } }
        assertEquals(listOf(true), f.targets)
        f.toggle()
        assertEquals(listOf(true, false), f.targets)
    }

    @Test fun rapidTogglesUseDisplayedStateAndReplaceThePendingTimer() = Fixture().use { f ->
        f.toggle()
        f.toggle()
        f.dispatcher.drain()
        assertEquals(listOf(false, true), f.targets)
        assertEquals(listOf(false, true), f.emissions)
        assertEquals(listOf(1_550L), f.delays)
        assertEquals(1, f.pendingJobs())
        f.wakeAfter(1_550L)
        assertEquals(listOf(false, true), f.emissions)
    }

    @Test fun confirmationCancelsRollbackAndLaterExternalPlaybackWins() = Fixture().use { f ->
        f.toggle()
        f.dispatcher.drain()
        f.publish(false)
        f.dispatcher.drain()
        assertEquals(0, f.pendingJobs())
        f.wakeAfter(1_550L)
        assertFalse(f.displayed)
        assertEquals(listOf(false), f.emissions)
        f.publish(true)
        assertTrue(f.displayed)
    }

    @Test fun falseOrThrowingDispatchDiscardsExpectationWithoutStartingRollback() {
        listOf(false, true).forEach { throws -> Fixture().use { f ->
            f.coordinator.togglePlayPause { target ->
                assertFalse(target())
                if (throws) error("Retired session")
                false
            }
            f.dispatcher.drain()
            assertTrue(f.displayed)
            assertTrue(f.emissions.isEmpty())
            assertTrue(f.delays.isEmpty())
            assertEquals(0, f.pendingJobs())
            f.publish(false)
            assertFalse(f.displayed)
        } }
    }

    @Test fun failedSecondDispatchClearsTheFirstExpectation() = Fixture().use { f ->
        f.toggle()
        f.dispatcher.drain()
        f.coordinator.togglePlayPause { target -> assertTrue(target()); false }
        assertTrue(f.displayed)
        assertEquals(listOf(false, true), f.emissions)
        f.publish(false)
        assertFalse(f.displayed)
        f.dispatcher.drain()
        assertEquals(0, f.pendingJobs())
    }

    @Test fun obsoleteGenerationCannotReemitFromItsTimer() = Fixture().use { f ->
        f.toggle()
        f.dispatcher.drain()
        f.generation++
        f.wakeAfter(1_550L)
        assertFalse(f.displayed)
        assertEquals(listOf(false), f.emissions)
        assertEquals(0, f.pendingJobs())
    }

    @Test fun sessionChangeCancelsRollbackAndKeepsTheLastRealStateUntilPublication() = Fixture().use { f ->
        f.toggle()
        f.dispatcher.drain()
        f.coordinator.onContextChanged()
        f.dispatcher.drain()
        assertEquals(0, f.pendingJobs())
        f.wakeAfter(1_550L)
        assertFalse(f.displayed)
        // A rejected dispatch re-emits the previous real state, as before the extraction.
        f.coordinator.togglePlayPause { false }
        assertTrue(f.displayed)
        f.publish(false)
        assertFalse(f.displayed)
    }

    @Test fun releaseCancelsQueuedWorkEvenWhileItsParentScopeIsAlive() = Fixture().use { f ->
        f.toggle()
        f.coordinator.cancelRollback()
        f.coordinator.reset()
        f.dispatcher.drain()
        f.wakeAfter(1_550L)
        assertTrue(f.scope.isActive)
        assertEquals(0, f.pendingJobs())
        assertTrue(f.delays.isEmpty())
        assertEquals(listOf(false), f.emissions)
        f.coordinator.cancelRollback()
        f.coordinator.reset()
    }

    @Test fun restartUsesTheReplacementScopeAndClearedRealState() = Fixture().use { f ->
        f.toggle()
        f.dispatcher.drain()
        f.generation++
        f.coordinator.cancelRollback()
        f.scope.cancel()
        f.coordinator.reset()
        f.dispatcher.drain()
        f.scope = CoroutineScope(SupervisorJob() + f.dispatcher)
        f.displayed = false // Release clears the published state before the next session arrives.
        f.toggle()
        f.dispatcher.drain()
        assertTrue(f.displayed)
        assertEquals(1, f.pendingJobs())
        f.wakeAfter(1_550L)
        assertFalse(f.displayed)
        assertEquals(listOf(false, true, false), f.emissions)
    }

    @Test fun parentScopeCancellationPreventsAnyLateEmission() = Fixture().use { f ->
        f.toggle()
        f.dispatcher.drain()
        f.scope.cancel()
        f.wakeAfter(1_550L)
        assertEquals(listOf(false), f.emissions)
        assertEquals(0, f.pendingJobs())
    }

    private class Fixture : Closeable {
        val dispatcher = QueuedDispatcher()
        var scope = CoroutineScope(SupervisorJob() + dispatcher)
        var generation = 1L
        var now = 1_000L
        var displayed = true
        val emissions = mutableListOf<Boolean>()
        val targets = mutableListOf<Boolean>()
        val delays = mutableListOf<Long>()
        private val pulse = Channel<Unit>(Channel.UNLIMITED)
        val coordinator = MusicOptimisticPlaybackCoordinator(
            publicationLock = Any(), scopeProvider = { scope }, currentGeneration = { generation },
            nowMs = { now }, displayedPlaying = { displayed },
            emitPlaying = { displayed = it; emissions += it },
            waitMs = { delays += it; pulse.receive() }
        )

        init { publish(true) }
        fun publish(playing: Boolean) { displayed = coordinator.applyOptimism(playing) }
        fun toggle() = coordinator.togglePlayPause { target -> targets += target(); true }
        fun wakeAfter(elapsedMs: Long) { now += elapsedMs; pulse.trySend(Unit); dispatcher.drain() }
        fun pendingJobs() = scope.coroutineContext[Job]!!.children.count()
        override fun close() { coordinator.cancelRollback(); scope.cancel(); dispatcher.drain(); pulse.close() }
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.addLast(block) }
        fun drain() {
            var steps = 0
            while (queue.isNotEmpty()) {
                check(++steps < 100) { "Unexpected unbounded work" }
                queue.removeFirst().run()
            }
        }
    }
}
