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
}
