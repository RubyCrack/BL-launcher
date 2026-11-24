package com.ruben.launcherruby.hardware.jancar.connection

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ServiceReconnectControllerTest {
    @Test fun retriesAreSingleAndBoundedWithBackoff() {
        val tasks = ArrayDeque<Pair<Runnable, Long>>()
        val waits = mutableListOf<Long>()
        var attempts = 0
        lateinit var controller: ServiceReconnectController
        controller = ServiceReconnectController(
            schedule = { task, delay -> tasks.add(task to delay) }, cancel = {},
            reconnect = { attempts++; controller.schedule() })
        controller.schedule()
        controller.schedule()
        assertEquals(1, tasks.size)
        while (tasks.isNotEmpty()) {
            val (task, wait) = tasks.removeFirst()
            waits += wait
            task.run()
        }
        assertEquals(5, attempts)
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L), waits)
        controller.schedule()
        assertTrue(tasks.isEmpty())
    }

    @Test fun connectionCancelsOldRetryAndResetsTheBudget() {
        val tasks = mutableListOf<Pair<Runnable, Long>>()
        val cancelled = mutableListOf<Runnable>()
        var attempts = 0
        val controller = ServiceReconnectController(
            schedule = { task, delay -> tasks += task to delay }, cancel = cancelled::add,
            reconnect = { attempts++ })
        controller.schedule()
        val old = tasks.single().first
        controller.connected()
        assertEquals(listOf(old), cancelled)
        old.run()
        assertEquals(0, attempts)
        controller.schedule()
        assertEquals(1000L, tasks.last().second)
        tasks.last().first.run()
        assertEquals(1, attempts)
    }

    @Test fun foregroundRetryRearmsOnlyAnExhaustedBurst() {
        val tasks = ArrayDeque<Runnable>()
        var attempts = 0
        lateinit var controller: ServiceReconnectController
        controller = ServiceReconnectController(
            schedule = { task, _ -> tasks.add(task) }, cancel = {},
            reconnect = { attempts++; controller.schedule() })
        controller.retryIfExhausted()
        assertTrue(tasks.isEmpty())
        controller.schedule()
        controller.retryIfExhausted()
        assertEquals(1, tasks.size)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals(5, attempts)
        controller.retryIfExhausted()
        controller.retryIfExhausted()
        assertEquals(1, tasks.size)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals(10, attempts)
        controller.connected()
        controller.retryIfExhausted()
        assertTrue(tasks.isEmpty())
    }

    @Test fun suspendCancelsPendingAndLateRetriesUntilWake() {
        val tasks = mutableListOf<Runnable>()
        val cancelled = mutableListOf<Runnable>()
        var attempts = 0
        val controller = ServiceReconnectController(
            schedule = { task, _ -> tasks += task }, cancel = cancelled::add,
            reconnect = { attempts++ })
        controller.schedule()
        val stale = tasks.single()
        controller.setEnabled(false)
        assertEquals(listOf(stale), cancelled)
        stale.run()
        controller.schedule()
        controller.retryIfExhausted()
        assertEquals(0, attempts)
        assertEquals(1, tasks.size)
        controller.setEnabled(true)
        controller.schedule()
        assertEquals(2, tasks.size)
        tasks.last().run()
        assertEquals(1, attempts)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun onScopePassesReasonCancelsPendingAndResetsOnConnected() = runTest {
        val scheduled = mutableListOf<Pair<Long, String?>>()
        var attempts = 0
        val controller = ServiceReconnectController.onScope(
            scope = backgroundScope,
            onScheduled = { delayMs, reason -> scheduled += delayMs to reason },
            reconnect = { attempts++ }
        )

        controller.schedule("bind_failed")
        assertEquals(listOf(1_000L to "bind_failed"), scheduled)
        controller.cancelPending()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(0, attempts)

        controller.schedule("binder_died")
        assertEquals(listOf(1_000L to "bind_failed", 2_000L to "binder_died"), scheduled)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, attempts)

        controller.connected()
        controller.schedule("reset")
        assertEquals(1_000L to "reset", scheduled.last())
    }
}
