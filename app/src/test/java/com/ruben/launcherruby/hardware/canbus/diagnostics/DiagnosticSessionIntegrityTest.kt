package com.ruben.launcherruby.hardware.canbus.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DiagnosticSessionIntegrityTest {

    @Test
    fun failedPeriodicEnqueueReleasesItsSlot() {
        var failEnqueue = false
        val admission = DiagnosticSessionAdmission { if (failEnqueue) error("executor unavailable") }
        val token = admission.start {}!!
        val kind = DiagnosticSessionAdmission.PeriodicWork.BACKUP
        failEnqueue = true
        assertThrows(IllegalStateException::class.java) { admission.enqueueIfAccepting(token, kind) {} }
        failEnqueue = false
        assertTrue(admission.enqueueIfAccepting(token, kind) {})
    }

    @Test
    fun periodicCommandsCoalesceWhileQueuedOrRunningAndReleaseTheirSlots() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(maxPendingEvents = 1) { queue.addLast(it) }
        val token = admission.start {}!!
        val backup = DiagnosticSessionAdmission.PeriodicWork.BACKUP
        val health = DiagnosticSessionAdmission.PeriodicWork.HEALTH
        var backups = 0
        assertTrue(admission.enqueueIfAccepting(token, backup) {
            backups++
            assertFalse(admission.enqueueIfAccepting(token, backup) {})
        })
        repeat(500) { assertFalse(admission.enqueueIfAccepting(token, backup) {}) }
        assertTrue(admission.enqueueIfAccepting(token, health) {})
        assertEquals(3, queue.size)
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(1, backups)
        assertTrue(admission.enqueueIfAccepting(token, backup) {})
    }

    @Test
    fun periodicFailureDoesNotBlockLaterWorkOrTheNextGeneration() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission { queue.addLast(it) }
        val kind = DiagnosticSessionAdmission.PeriodicWork.HEALTH
        val first = admission.start {}!!
        queue.removeFirst().run()
        assertTrue(admission.enqueueIfAccepting(first, kind) { error("writer failed") })
        assertThrows(IllegalStateException::class.java) { queue.removeFirst().run() }
        assertTrue(admission.enqueueIfAccepting(first, kind) {})
        admission.stop {}
        val second = admission.start {}!!
        assertFalse(admission.enqueueIfAccepting(first, kind) {})
        assertTrue(admission.enqueueIfAccepting(second, kind) {})
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertTrue(admission.enqueueIfAccepting(second, kind) {})
    }

    @Test
    fun sizeLimitFromADrainingGenerationCannotStopANewSession() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission { queue.addLast(it) }
        val old = admission.start {}!!
        admission.log("limit") { token, _ ->
            assertNull(admission.stopWithDropped(token) { _, _ -> error("stale stop") })
        }
        assertEquals(old, admission.stop {})
        val current = admission.start {}!!
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertTrue(admission.isAccepting)
        assertEquals(current, admission.stopWithDropped(current) { _, _ -> })
    }

    @Test
    fun acceptedCommandsDrainFifoAndKeepTheirGeneration() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission { command -> queue.addLast(command) }
        val seen = mutableListOf<String>()

        val firstToken = admission.start { token -> seen += "start:$token" }
        admission.log("before-stop") { token, event -> seen += "$token:$event" }
        val stoppedToken = admission.stop { token -> seen += "stop:$token" }
        admission.log("after-stop") { token, event -> seen += "$token:$event" }
        val secondToken = admission.start { token -> seen += "start:$token" }
        admission.log("after-restart") { token, event -> seen += "$token:$event" }

        while (queue.isNotEmpty()) queue.removeFirst().run()

        assertEquals(1L, firstToken)
        assertEquals(1L, stoppedToken)
        assertEquals(2L, secondToken)
        assertEquals(
            listOf("start:1", "1:before-stop", "stop:1", "start:2", "2:after-restart"),
            seen
        )
    }

    @Test
    fun concurrentStartsAdmitOnlyOneGeneration() {
        val queue = mutableListOf<Runnable>()
        val admission = DiagnosticSessionAdmission { command ->
            synchronized(queue) { queue += command }
        }
        val ready = CountDownLatch(16)
        val go = CountDownLatch(1)
        val admitted = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(16)

        try {
            repeat(16) {
                pool.execute {
                    ready.countDown()
                    go.await()
                    if (admission.start { } != null) admitted.incrementAndGet()
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            go.countDown()
            pool.shutdown()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, admitted.get())
        assertTrue(admission.isAccepting)
        assertEquals(1L, admission.activeToken)
        synchronized(queue) { assertEquals(1, queue.size) }
    }

    @Test
    fun failedStartConsumesGenerationWithoutLeavingAdmissionOpen() {
        var failEnqueue = true
        val admission = DiagnosticSessionAdmission {
            if (failEnqueue) {
                failEnqueue = false
                error("enqueue failed")
            }
        }

        assertThrows(IllegalStateException::class.java) {
            admission.start {}
        }
        assertEquals(1L, admission.activeToken)
        assertFalse(admission.isAccepting)

        assertEquals(2L, admission.start {})
    }

    @Test
    fun stopAndRestartCannotPassAProducerPausedDuringAdmission() {
        val queue = ArrayDeque<Runnable>()
        val pauseNextEnqueue = AtomicBoolean(false)
        val enqueueEntered = CountDownLatch(1)
        val releaseEnqueue = CountDownLatch(1)
        val admission = DiagnosticSessionAdmission { command ->
            queue.addLast(command)
            if (pauseNextEnqueue.compareAndSet(true, false)) {
                enqueueEntered.countDown()
                assertTrue(releaseEnqueue.await(5, TimeUnit.SECONDS))
            }
        }
        val seen = mutableListOf<String>()
        admission.start({})
        pauseNextEnqueue.set(true)
        val producer = Thread {
            admission.log("event") { token, event -> seen += "$token:$event" }
        }
        val stopToken = AtomicReference<Long?>()
        val restartToken = AtomicReference<Long?>()
        val controlFinished = CountDownLatch(1)
        val control = Thread {
            enqueueEntered.await()
            stopToken.set(admission.stop { token -> seen += "stop:$token" })
            restartToken.set(admission.start { token -> seen += "start:$token" })
            controlFinished.countDown()
        }

        producer.start()
        assertTrue(enqueueEntered.await(5, TimeUnit.SECONDS))
        control.start()
        assertFalse(controlFinished.await(100, TimeUnit.MILLISECONDS))
        releaseEnqueue.countDown()
        producer.join(5_000)
        assertTrue(controlFinished.await(5, TimeUnit.SECONDS))

        while (queue.isNotEmpty()) queue.removeFirst().run()

        assertEquals(1L, stopToken.get())
        assertEquals(2L, restartToken.get())
        assertEquals(listOf("1:event", "stop:1", "start:2"), seen)
    }

    @Test
    fun staleScheduledCallbackAndOldFailureCannotAffectNewGeneration() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission { command -> queue.addLast(command) }
        val firstToken = admission.start({})!!
        assertEquals(firstToken, admission.stop({})!!)
        val secondToken = admission.start({})!!
        val callbacks = mutableListOf<Long>()

        assertFalse(admission.enqueueIfAccepting(firstToken, DiagnosticSessionAdmission.PeriodicWork.BACKUP) { callbacks += it })
        assertTrue(admission.enqueueIfAccepting(secondToken, DiagnosticSessionAdmission.PeriodicWork.BACKUP) { callbacks += it })
        assertFalse(admission.fail(firstToken))
        assertTrue(admission.isAccepting)
        assertEquals(secondToken, admission.activeToken)

        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(listOf(secondToken), callbacks)
    }

    @Test
    fun pendingCapacityIsExactAndControlsRemainAdmitted() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(
            enqueue = { command -> queue.addLast(command) },
            maxPendingEvents = 2
        )
        val seen = mutableListOf<String>()

        admission.start { token -> seen += "start:$token" }
        assertTrue(admission.log("first") { token, event, dropped ->
            seen += "$token:$event:$dropped"
        })
        assertTrue(admission.log("second") { token, event, dropped ->
            seen += "$token:$event:$dropped"
        })
        assertFalse(admission.log("third") { _, _, _ -> error("dropped event ran") })
        assertTrue(admission.flush { token -> seen += "flush:$token" })
        assertTrue(admission.enqueueIfAccepting(1L, DiagnosticSessionAdmission.PeriodicWork.BACKUP) { token -> seen += "periodic:$token" })
        assertEquals(1L, admission.stop { token, dropped -> seen += "stop:$token:$dropped" })

        while (queue.isNotEmpty()) queue.removeFirst().run()

        assertEquals(
            listOf("start:1", "1:first:0", "1:second:0", "flush:1", "periodic:1", "stop:1:1"),
            seen
        )
    }

    @Test
    fun reservedEventsShareTheHardLimitAndStayInOrderAcrossStop() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(maxPendingEvents = 3, reservedEventSlots = 2) { queue.addLast(it) }
        val seen = mutableListOf<String>()
        val append: (Long, String, Long) -> Unit = { token, event, dropped -> seen += "$token:$event:$dropped" }

        val first = admission.start { seen += "start:$it" }
        assertTrue(admission.log("pid", append))
        assertFalse(admission.log("pid-overflow", append))
        assertTrue(admission.log("fap-one", first, useReservedCapacity = true, command = append))
        assertTrue(admission.log("fap-two", first, useReservedCapacity = true, command = append))
        assertFalse(admission.log("fap-overflow", first, useReservedCapacity = true, command = append))
        admission.stop { token, dropped -> seen += "stop:$token:$dropped" }
        assertFalse(admission.log("after-stop", first, useReservedCapacity = true, command = append))
        val second = admission.start { seen += "start:$it" }
        assertFalse(admission.log("wrong-token", first, useReservedCapacity = true, command = append))
        assertFalse(admission.log("new-at-limit", second, useReservedCapacity = true, command = append))

        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertTrue(admission.log("new-fap", second, useReservedCapacity = true, command = append))
        queue.removeFirst().run()

        assertEquals(listOf("start:1", "1:pid:0", "1:fap-one:1", "1:fap-two:0", "stop:1:1", "start:2", "2:new-fap:1"), seen)
    }

    @Test
    fun droppedEventsAggregateAndRecoverWhenACommandDrains() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(
            enqueue = { command -> queue.addLast(command) },
            maxPendingEvents = 1
        )
        val seen = mutableListOf<String>()

        admission.start {}
        assertTrue(admission.log("first") { _, event, dropped -> seen += "$event:$dropped" })
        assertFalse(admission.log("dropped-1") { _, _, _ -> error("dropped event ran") })
        assertFalse(admission.log("dropped-2") { _, _, _ -> error("dropped event ran") })

        queue.removeFirst().run()
        queue.removeFirst().run()

        assertTrue(admission.log("recovered") { _, event, dropped -> seen += "$event:$dropped" })
        queue.removeFirst().run()
        assertTrue(admission.log("steady") { _, event, dropped -> seen += "$event:$dropped" })
        queue.removeFirst().run()

        assertEquals(listOf("first:0", "recovered:2", "steady:0"), seen)
    }

    @Test
    fun dropsAreIsolatedBetweenGenerations() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(
            enqueue = { command -> queue.addLast(command) },
            maxPendingEvents = 1
        )
        val seen = mutableListOf<String>()

        admission.start { token -> seen += "start:$token" }
        admission.log("old") { token, event, dropped -> seen += "$token:$event:$dropped" }
        assertFalse(admission.log("old-drop-1") { _, _, _ -> error("dropped event ran") })
        assertFalse(admission.log("old-drop-2") { _, _, _ -> error("dropped event ran") })
        admission.stop { token, dropped -> seen += "stop:$token:$dropped" }

        admission.start { token -> seen += "start:$token" }
        assertFalse(admission.log("new-dropped-by-global-cap") { _, _, _ -> error("dropped event ran") })

        // Drain the old generation, then the new generation can accept an event and report
        // only the drop that happened in its own generation.
        while (queue.size > 1) queue.removeFirst().run()
        assertTrue(admission.log("new") { token, event, dropped -> seen += "$token:$event:$dropped" })
        admission.stop { token, dropped -> seen += "stop:$token:$dropped" }

        while (queue.isNotEmpty()) queue.removeFirst().run()

        assertEquals(
            listOf("start:1", "1:old:0", "stop:1:2", "start:2", "2:new:1", "stop:2:0"),
            seen
        )
    }

    @Test
    fun stopReportsDropsThatHaveNoLaterAcceptedEvent() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(
            enqueue = { command -> queue.addLast(command) },
            maxPendingEvents = 1
        )
        var stopDrops = 0L

        admission.start {}
        admission.log("accepted") { _, _, _ -> }
        repeat(3) { index ->
            assertFalse(admission.log("drop-$index") { _, _, _ -> error("dropped event ran") })
        }
        admission.stop { _, dropped -> stopDrops = dropped }

        while (queue.isNotEmpty()) queue.removeFirst().run()

        assertEquals(3L, stopDrops)
    }

    @Test
    fun failedGenerationClearsUnreportedDrops() {
        val queue = ArrayDeque<Runnable>()
        val admission = DiagnosticSessionAdmission(
            maxPendingEvents = 1,
            enqueue = { command -> queue.addLast(command) }
        )
        val seen = mutableListOf<Long>()

        admission.start {}
        admission.log("accepted") { _, _, _ -> }
        assertFalse(admission.log("dropped") { _, _, _ -> error("dropped event ran") })
        assertTrue(admission.fail(1L))
        queue.removeFirst().run()
        queue.removeFirst().run()
        admission.start {}
        assertTrue(admission.log("new") { _, _, dropped -> seen += dropped })
        queue.removeFirst().run()
        queue.removeFirst().run()
        assertEquals(listOf(0L), seen)
    }

    @Test
    fun enqueueFailureRollsBackPendingAndDroppedAccounting() {
        val queue = ArrayDeque<Runnable>()
        var failEnqueue = false
        val admission = DiagnosticSessionAdmission(
            enqueue = { command ->
                if (failEnqueue) error("enqueue failed")
                queue.addLast(command)
            },
            maxPendingEvents = 1
        )
        val seen = mutableListOf<Long>()

        admission.start {}
        admission.log("accepted") { _, _, _ -> }
        assertFalse(admission.log("dropped") { _, _, _ -> error("dropped event ran") })
        queue.removeFirst().run()
        queue.removeFirst().run()

        failEnqueue = true
        assertThrows(IllegalStateException::class.java) {
            admission.log("recovery") { _, _, dropped -> seen += dropped }
        }
        failEnqueue = false
        assertTrue(admission.log("recovery") { _, _, dropped -> seen += dropped })
        queue.removeFirst().run()

        assertEquals(listOf(1L), seen)
    }

    @Test
    fun sameTimestampAllocationPreservesExistingFile() {
        val directory = Files.createTempDirectory("canbus-allocator-test").toFile()
        try {
            val first = DiagnosticFileAllocator.createNewFile(directory, "canbus_2026-09-17_12-00-00")
            first.writeText("first")
            val second = DiagnosticFileAllocator.createNewFile(directory, "canbus_2026-09-17_12-00-00")

            assertNotEquals(first.name, second.name)
            assertEquals("first", first.readText())
            assertFalse(second.createNewFile())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun failedWriterKeepsPartialFileOwnedByItsSessionOnly() {
        val partialFile = Any()

        assertEquals(partialFile, resourceForSession(partialFile, 1L, 1L))
        assertNull(resourceForSession(partialFile, 1L, 2L))
    }

    @Test
    fun flushFailureStillAttemptsCloseAndReportsOnce() {
        var flushes = 0
        var closes = 0
        var reports = 0

        val closed = DiagnosticWriterCloser.close(
            writer = Any(),
            flush = {
                flushes++
                error("flush failed")
            },
            close = { closes++ },
            reportFailure = { reports++ }
        )

        assertFalse(closed)
        assertEquals(1, flushes)
        assertEquals(1, closes)
        assertEquals(1, reports)
    }

    @Test
    fun closeFailureReturnsUnsuccessfulAfterFlush() {
        var flushes = 0
        var closes = 0
        var reports = 0

        val closed = DiagnosticWriterCloser.close(
            writer = Any(),
            flush = { flushes++ },
            close = {
                closes++
                error("close failed")
            },
            reportFailure = { reports++ }
        )

        assertFalse(closed)
        assertEquals(1, flushes)
        assertEquals(1, closes)
        assertEquals(1, reports)
    }

    @Test
    fun simultaneousFlushAndCloseFailuresReportOnlyTheFirstFailure() {
        var closes = 0
        var reports = 0

        val closed = DiagnosticWriterCloser.close(
            writer = Any(),
            flush = { error("flush failed") },
            close = {
                closes++
                error("close failed")
            },
            reportFailure = { reports++ }
        )

        assertFalse(closed)
        assertEquals(1, closes)
        assertEquals(1, reports)
    }
}
