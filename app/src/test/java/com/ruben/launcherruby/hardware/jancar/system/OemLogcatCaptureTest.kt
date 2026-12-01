package com.ruben.launcherruby.hardware.jancar.system

import kotlinx.coroutines.*
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OemLogcatCaptureTest {
    @Test fun acceptedStartStopsOnceButRejectedStartDoesNotStop() = runTest {
        var stops = 0
        assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { stops++; true }))
        assertEquals(OemCaptureResult.REJECTED, capture(0L, { false }, { stops++; true }))
        assertEquals(1, stops)
    }

    @Test fun rejectedOrThrowingStopHasAnExplicitFailureResult() = runTest {
        assertEquals(OemCaptureResult.STOP_FAILED, capture(0L, { true }, { false }))
        assertEquals(OemCaptureResult.STOP_FAILED, capture(0L, { true }, { error("OEM unavailable") }))
    }

    @Test fun closingTheOwnerDuringCaptureStillStopsAndPropagatesCancellation() = runTest {
        var stops = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            capture(60_000L, { true }, { stops++; true })
            fail("Cancellation must not become a success")
        }
        job.cancelAndJoin()
        assertEquals(1, stops)
        assertTrue(job.isCancelled)
    }

    @Test fun acceptedStartCallbackAfterOwnerCancellationIsStillPairedWithStop() = runTest {
        val startReply = CompletableDeferred<Boolean>()
        var stops = 0
        var startedNotified = false
        var startUncertain = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val stopScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
            captureOemLogcatFor(
                stopScope = stopScope,
                durationMs = 60_000L,
                start = { OemCaptureStartAttempt(startReply) },
                stop = { stops++; OemCaptureResult.STOPPED },
                onStartUncertain = { startUncertain++ },
                onStarted = { startedNotified = true }
            )
        }
        try {
            job.cancel()
            job.join()
            assertEquals(0, stops)
            assertEquals(1, startUncertain)
            assertEquals(OemCaptureResult.BUSY,
                capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            startReply.complete(true)
            runCurrent()
            assertEquals(1, stops)
            assertFalse(startedNotified)
        } finally {
            startReply.complete(false)
            job.cancelAndJoin()
        }
    }

    @Test fun startWaitTimesOutButLateAcceptanceStopsBeforeAdmissionReopens() = runTest {
        val startReply = CompletableDeferred<Boolean>()
        val stopReply = CompletableDeferred<OemCaptureResult>()
        val exportReply = CompletableDeferred<Unit>()
        var stops = 0
        var exports = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            capture(0L, { startReply.await() }, {
                stops++
                stopReply.await() == OemCaptureResult.STOPPED
            }, afterLateStop = {
                assertEquals(OemCaptureResult.STOPPED, it)
                exports++
                exportReply.await()
            }, startTimeoutMs = 1_000L)
        }

        assertEquals(OemCaptureResult.START_TIMED_OUT, owner.await())
        assertEquals(0, stops)
        assertEquals(OemCaptureResult.BUSY,
            capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))

        startReply.complete(true)
        runCurrent()
        assertEquals(1, stops)
        assertEquals(0, exports)
        assertEquals(OemCaptureResult.BUSY,
            capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))

        stopReply.complete(OemCaptureResult.STOPPED)
        runCurrent()
        assertEquals(1, stops)
        assertEquals(1, exports)
        assertEquals(OemCaptureResult.BUSY,
            capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))

        exportReply.complete(Unit)
        runCurrent()
        assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { true }))
    }

    @Test fun timedOutStartThatWasStillQueuedIsCancelledAndReleasesAdmission() = runTest {
        val startReply = CompletableDeferred<Boolean>()
        var cancelledBeforeDispatch = false
        var stops = 0
        val result = captureOemLogcatFor(
            stopScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            durationMs = 0L,
            startTimeoutMs = 1_000L,
            start = {
                OemCaptureStartAttempt(startReply) {
                    cancelledBeforeDispatch = true
                    true
                }
            },
            stop = { stops++; OemCaptureResult.STOPPED }
        )

        assertEquals(OemCaptureResult.REJECTED, result)
        assertTrue(cancelledBeforeDispatch)
        assertEquals(0, stops)
        assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { true }))
    }

    @Test fun lateRejectedStartRunsCleanupAndReleasesAdmission() = runTest {
        val startReply = CompletableDeferred<Boolean>()
        var rejectedCleanup = 0
        var stops = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            captureOemLogcatFor(
                stopScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                durationMs = 0L,
                startTimeoutMs = 1_000L,
                start = { OemCaptureStartAttempt(startReply) },
                stop = { stops++; OemCaptureResult.STOPPED },
                onLateStartRejected = { rejectedCleanup++ }
            )
        }

        assertEquals(OemCaptureResult.START_TIMED_OUT, owner.await())
        startReply.complete(false)
        runCurrent()
        assertEquals(1, rejectedCleanup)
        assertEquals(0, stops)
        assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { true }))
    }

    @Test fun concurrentCallerCannotStartOrStopWhileStartIsPending() = runTest {
        val startReply = CompletableDeferred<Boolean>()
        var starts = 0
        var stops = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            capture(0L, { starts++; startReply.await() }, { stops++; true })
        }
        try {
            assertEquals(1, starts)
            assertEquals(OemCaptureResult.BUSY,
                capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            assertEquals(0, stops)
            startReply.complete(true)
            assertEquals(OemCaptureResult.STOPPED, owner.await())
            assertEquals(1, stops)
        } finally {
            startReply.complete(false)
            owner.cancelAndJoin()
        }
    }

    @Test fun concurrentCallerCannotStartOrStopWhileStopIsPending() = runTest {
        val stopReply = CompletableDeferred<Boolean>()
        var stops = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            capture(0L, { true }, { stops++; stopReply.await() })
        }
        try {
            assertEquals(1, stops)
            assertEquals(OemCaptureResult.BUSY,
                capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            stopReply.complete(true)
            assertEquals(OemCaptureResult.STOPPED, owner.await())
            assertEquals(1, stops)
        } finally {
            stopReply.complete(false)
            owner.cancelAndJoin()
        }
    }

    @Test fun exportKeepsAdmissionAfterOwnerCancellationUntilItCompletes() = runTest {
        val exportReply = CompletableDeferred<Unit>()
        var stops = 0
        var exports = 0
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            capture(0L, { true }, { stops++; true }, afterStop = {
                assertEquals(OemCaptureResult.STOPPED, it)
                exports++
                exportReply.await()
            })
        }
        try {
            assertEquals(1, stops)
            assertEquals(1, exports)
            assertEquals(OemCaptureResult.BUSY,
                capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            owner.cancel()
            assertFalse(owner.isCompleted)
            assertEquals(OemCaptureResult.BUSY,
                capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            exportReply.complete(Unit)
            owner.join()
            assertTrue(owner.isCancelled)
            assertEquals(1, stops)
            assertEquals(1, exports)
            assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { true }))
        } finally {
            exportReply.complete(Unit)
            owner.cancelAndJoin()
        }
    }

    @Test fun throwingStartReleasesAdmissionWithoutCallingStop() = runTest {
        val failure = IllegalStateException("START failed")
        val actual = runCatching {
            capture(0L, { throw failure }, { error("Rejected START cannot STOP") })
        }.exceptionOrNull()
        assertEquals(failure.javaClass, actual?.javaClass)
        assertEquals(failure.message, actual?.message)
        assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { true }))
    }

    @Test fun throwingExportReleasesAdmissionAfterStoppingOnce() = runTest {
        val failure = IllegalStateException("Export failed")
        var stops = 0
        val actual = runCatching {
            capture(0L, { true }, { stops++; true }, afterStop = { throw failure })
        }.exceptionOrNull()
        assertEquals(failure.javaClass, actual?.javaClass)
        assertEquals(failure.message, actual?.message)
        assertEquals(1, stops)
        assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { true }))
    }

    @Test fun stopTimeoutReleasesTheWaiterButKeepsAdmissionUntilTheStopSettles() = runTest {
        val stopReply = CompletableDeferred<Boolean>()
        assertEquals(OemCaptureResult.STOP_FAILED, withTimeout(3_000L) {
            capture(0L, { true }, { stopReply.await() })
        })
        assertEquals(OemCaptureResult.BUSY,
            capture(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
        stopReply.complete(true)
        assertEquals(OemCaptureResult.STOPPED, capture(0L, { true }, { true }))
    }

    @Test fun cancelledStopScopeStillRunsStopAndAfterStop() = runTest {
        val stopScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        stopScope.cancel()
        var stops = 0
        var afterStops = 0
        val result = captureOemLogcatFor(
            stopScope = stopScope,
            durationMs = 0L,
            start = { OemCaptureStartAttempt(CompletableDeferred(true)) },
            stop = { stops++; OemCaptureResult.STOPPED },
            afterStop = { afterStops++; assertEquals(OemCaptureResult.STOPPED, it) }
        )
        assertEquals(OemCaptureResult.STOPPED, result)
        assertEquals(1, stops)
        assertEquals(1, afterStops)
    }

    private suspend fun TestScope.capture(
        durationMs: Long,
        start: suspend () -> Boolean,
        stop: suspend () -> Boolean,
        afterStop: suspend (OemCaptureResult) -> Unit = {},
        startTimeoutMs: Long = 5_000L,
        afterLateStop: suspend (OemCaptureResult) -> Unit = {}
    ): OemCaptureResult {
        val stopScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val startScope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))
        return captureOemLogcatFor(stopScope, durationMs, startTimeoutMs, start = {
            OemCaptureStartAttempt(startScope.async(start = CoroutineStart.UNDISPATCHED) { start() })
        }, stop = {
            if (stop()) OemCaptureResult.STOPPED else OemCaptureResult.STOP_FAILED
        }, afterStop = afterStop, afterLateStop = afterLateStop)
    }
}
