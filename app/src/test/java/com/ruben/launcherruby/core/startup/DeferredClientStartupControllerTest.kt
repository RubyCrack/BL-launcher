package com.ruben.launcherruby.core.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DeferredClientStartupControllerTest {

    @Test
    fun `extern can is the last deferred client`() {
        assertEquals(DeferredClientStep.EXTERN_CAN, DeferredClientStep.values().last())
    }
    private class FatalClientError : Error("fatal")

    @Test
    fun `clients run once in declared order with spacing`() {
        val scheduled = mutableListOf<Pair<Runnable, Long>>()
        val executed = mutableListOf<DeferredClientStep>()
        var completed = 0
        val controller = DeferredClientStartupController(
            schedule = { task, delay -> scheduled += task to delay },
            execute = executed::add,
            onMark = { _, _ -> },
            onCompleted = { completed++ }
        )

        assertTrue(controller.start())
        assertFalse(controller.start())
        while (scheduled.isNotEmpty()) {
            val (task, delay) = scheduled.removeAt(0)
            assertEquals(if (executed.isEmpty()) 0L else 150L, delay)
            task.run()
        }

        assertEquals(DeferredClientStep.values().toList(), executed)
        assertEquals(1, completed)
    }

    @Test
    fun `failed client does not prevent later clients`() {
        val scheduled = ArrayDeque<Runnable>()
        val executed = mutableListOf<DeferredClientStep>()
        val failures = mutableListOf<DeferredClientStep>()
        val controller = DeferredClientStartupController(
            schedule = { task, _ -> scheduled.add(task) },
            execute = { step ->
                executed += step
                if (step == DeferredClientStep.MEDIA_SOURCE) error("test")
            },
            onMark = { step, event ->
                if (event.startsWith("failed:")) failures += step
            },
            onCompleted = {}
        )

        controller.start()
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()

        assertEquals(DeferredClientStep.values().toList(), executed)
        assertEquals(listOf(DeferredClientStep.MEDIA_SOURCE), failures)
    }

    @Test
    fun `concurrent starts have one winner`() {
        val controller = DeferredClientStartupController(
            schedule = { _, _ -> },
            execute = {},
            onMark = { _, _ -> },
            onCompleted = {}
        )
        val winners = AtomicInteger()
        val pool = Executors.newFixedThreadPool(16)
        val start = CountDownLatch(1)
        val done = CountDownLatch(16)
        try {
            repeat(16) {
                pool.execute {
                    start.await()
                    if (controller.start()) winners.incrementAndGet()
                    done.countDown()
                }
            }
            start.countDown()

            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(1, winners.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `fatal client error propagates without scheduling later clients`() {
        val scheduled = ArrayDeque<Runnable>()
        val attempted = mutableListOf<DeferredClientStep>()
        var completed = false
        val controller = DeferredClientStartupController(
            schedule = { task, _ -> scheduled.add(task) },
            execute = { step ->
                attempted += step
                throw FatalClientError()
            },
            onMark = { _, _ -> },
            onCompleted = { completed = true }
        )

        controller.start()
        try {
            scheduled.removeFirst().run()
            throw AssertionError("Expected FatalClientError")
        } catch (_: FatalClientError) {
            // Expected fatal propagation.
        }

        assertEquals(listOf(DeferredClientStep.APP_REGISTRY), attempted)
        assertTrue(scheduled.isEmpty())
        assertFalse(completed)
    }

    @Test
    fun `pause on acc off stops pending steps and resumeIfPending continues`() {
        val scheduled = ArrayDeque<Pair<Runnable, Long>>()
        val executed = mutableListOf<DeferredClientStep>()
        var awake = true
        var completed = 0
        val controller = DeferredClientStartupController(
            schedule = { task, delay -> scheduled.addLast(task to delay) },
            execute = executed::add,
            onMark = { _, _ -> },
            onCompleted = { completed++ },
            isPowerAwake = { awake }
        )

        assertTrue(controller.start())
        scheduled.removeFirst().first.run()
        assertEquals(listOf(DeferredClientStep.APP_REGISTRY), executed)
        assertEquals(1, scheduled.size)

        // ACC_OFF pauses before the pending runnable runs; quick ACC_ON reschedules cleanly without duplicates.
        awake = false
        controller.pause()
        val staleTask = scheduled.removeFirst().first
        staleTask.run()
        assertEquals(listOf(DeferredClientStep.APP_REGISTRY), executed)

        awake = true
        controller.resumeIfPending()
        assertEquals(1, scheduled.size)
        assertEquals(0L, scheduled.first().second)

        // Even if the stale task runs after resume, generation check ignores it.
        staleTask.run()
        assertEquals(listOf(DeferredClientStep.APP_REGISTRY), executed)

        while (scheduled.isNotEmpty()) {
            scheduled.removeFirst().first.run()
        }
        assertEquals(DeferredClientStep.values().toList(), executed)
        assertEquals(1, completed)
    }

    @Test
    fun `start while power off stays paused and resumeIfPending retries failed steps`() {
        val scheduled = ArrayDeque<Runnable>()
        val executed = mutableListOf<DeferredClientStep>()
        var awake = false
        var failRadio = true
        var completed = 0
        val controller = DeferredClientStartupController(
            schedule = { task, _ -> scheduled.addLast(task) },
            execute = { step ->
                executed += step
                if (step == DeferredClientStep.RADIO && failRadio) error("binder unavailable")
            },
            onMark = { _, _ -> },
            onCompleted = { completed++ },
            isPowerAwake = { awake }
        )

        assertTrue(controller.start())
        assertTrue(scheduled.isEmpty())

        awake = true
        controller.resumeIfPending()
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()
        assertEquals(DeferredClientStep.values().toList(), executed)
        assertEquals(1, completed)

        // Retry after outage runs only the failed RADIO step without repeating onCompleted.
        failRadio = false
        executed.clear()
        controller.resumeIfPending()
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()
        assertEquals(listOf(DeferredClientStep.RADIO), executed)
        assertEquals(1, completed)
    }

    @Test
    fun `pause and resume during executing step neither duplicates nor skips steps`() {
        val scheduled = ArrayDeque<Runnable>()
        val executed = mutableListOf<DeferredClientStep>()
        var awake = true
        var completed = 0
        lateinit var controller: DeferredClientStartupController
        controller = DeferredClientStartupController(
            schedule = { task, _ -> scheduled.addLast(task) },
            execute = { step ->
                executed += step
                if (step == DeferredClientStep.APP_REGISTRY) {
                    awake = false
                    controller.pause()
                    awake = true
                    controller.resumeIfPending()
                }
            },
            onMark = { _, _ -> },
            onCompleted = { completed++ },
            isPowerAwake = { awake }
        )

        assertTrue(controller.start())
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()
        assertEquals(DeferredClientStep.values().toList(), executed)
        assertEquals(1, completed)
    }
}
