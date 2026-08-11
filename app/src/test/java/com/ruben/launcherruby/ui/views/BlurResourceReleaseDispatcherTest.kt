package com.ruben.launcherruby.ui.views

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test

class BlurResourceReleaseDispatcherTest {
    @Test
    fun requestDispatchesReleaseWithoutRunningItInline() {
        val dispatcher = QueuedDispatcher()
        var releaseCalls = 0
        val release = BlurResourceReleaseDispatcher(dispatcher) { releaseCalls++ }

        release.request()

        assertEquals(0, releaseCalls)
        assertEquals(1, dispatcher.queuedCount)

        dispatcher.runNext()

        assertEquals(1, releaseCalls)
    }

    @Test
    fun concurrentRequestsAreCoalescedUntilQueuedReleaseCompletes() {
        val dispatcher = QueuedDispatcher()
        var releaseCalls = 0
        val release = BlurResourceReleaseDispatcher(dispatcher) { releaseCalls++ }

        release.request()
        release.request()

        assertEquals(1, dispatcher.queuedCount)
        dispatcher.runNext()
        assertEquals(1, releaseCalls)

        release.request()
        dispatcher.runNext()

        assertEquals(2, releaseCalls)
    }

    @Test
    fun requestArrivingDuringReleaseTriggersAnotherSerializedPass() {
        val dispatcher = QueuedDispatcher()
        var releaseCalls = 0
        lateinit var release: BlurResourceReleaseDispatcher
        release = BlurResourceReleaseDispatcher(dispatcher) {
            releaseCalls++
            if (releaseCalls == 1) release.request()
        }

        release.request()
        dispatcher.runNext()

        assertEquals(2, releaseCalls)
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        val queuedCount: Int
            get() = tasks.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runNext() {
            tasks.removeFirst().run()
        }
    }
}
