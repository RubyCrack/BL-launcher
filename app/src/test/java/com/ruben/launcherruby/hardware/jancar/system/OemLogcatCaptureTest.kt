package com.ruben.launcherruby.hardware.jancar.system

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class OemLogcatCaptureTest {
    @Test fun acceptedStartStopsOnceButRejectedStartDoesNotStop() = runBlocking {
        var stops = 0
        assertEquals(OemCaptureResult.STOPPED, captureOemLogcatFor(0L, { true }, { stops++; true }))
        assertEquals(OemCaptureResult.REJECTED, captureOemLogcatFor(0L, { false }, { stops++; true }))
        assertEquals(1, stops)
    }

    @Test fun rejectedOrThrowingStopHasAnExplicitFailureResult() = runBlocking {
        assertEquals(OemCaptureResult.STOP_FAILED, captureOemLogcatFor(0L, { true }, { false }))
        assertEquals(OemCaptureResult.STOP_FAILED, captureOemLogcatFor(0L, { true }, { error("OEM unavailable") }))
    }

    @Test fun closingTheOwnerDuringCaptureStillStopsAndPropagatesCancellation() = runBlocking {
        var stops = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            captureOemLogcatFor(60_000L, { true }, { stops++; true })
            fail("Cancellation must not become a success")
        }
        job.cancelAndJoin()
        assertEquals(1, stops)
        assertTrue(job.isCancelled)
    }

    @Test fun acceptedStartCallbackAfterOwnerCancellationIsStillPairedWithStop() = runBlocking {
        lateinit var startReply: Continuation<Boolean>
        var startReplied = false
        var stops = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            captureOemLogcatFor(60_000L, { suspendCoroutine { startReply = it } }, { stops++; true })
        }
        try {
            job.cancel()
            assertEquals(0, stops)
            assertEquals(OemCaptureResult.BUSY,
                captureOemLogcatFor(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            startReply.resume(true)
            startReplied = true
            job.join()
            assertEquals(1, stops)
        } finally {
            if (!startReplied) startReply.resume(false)
            job.cancelAndJoin()
        }
    }

    @Test fun concurrentCallerCannotStartOrStopWhileStartIsPending() = runBlocking {
        val startReply = CompletableDeferred<Boolean>()
        var starts = 0
        var stops = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            captureOemLogcatFor(0L, { starts++; startReply.await() }, { stops++; true })
        }
        try {
            assertEquals(1, starts)
            assertEquals(OemCaptureResult.BUSY,
                captureOemLogcatFor(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            assertEquals(0, stops)
            startReply.complete(true)
            assertEquals(OemCaptureResult.STOPPED, owner.await())
            assertEquals(1, stops)
        } finally {
            startReply.complete(false)
            owner.cancelAndJoin()
        }
    }

    @Test fun concurrentCallerCannotStartOrStopWhileStopIsPending() = runBlocking {
        val stopReply = CompletableDeferred<Boolean>()
        var stops = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            captureOemLogcatFor(0L, { true }, { stops++; stopReply.await() })
        }
        try {
            assertEquals(1, stops)
            assertEquals(OemCaptureResult.BUSY,
                captureOemLogcatFor(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            stopReply.complete(true)
            assertEquals(OemCaptureResult.STOPPED, owner.await())
            assertEquals(1, stops)
        } finally {
            stopReply.complete(false)
            owner.cancelAndJoin()
        }
    }

    @Test fun exportKeepsAdmissionAfterOwnerCancellationUntilItCompletes() = runBlocking {
        val exportReply = CompletableDeferred<Unit>()
        var stops = 0
        var exports = 0
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            captureOemLogcatFor(0L, { true }, { stops++; true }, afterStop = {
                assertEquals(OemCaptureResult.STOPPED, it)
                exports++
                exportReply.await()
            })
        }
        try {
            assertEquals(1, stops)
            assertEquals(1, exports)
            assertEquals(OemCaptureResult.BUSY,
                captureOemLogcatFor(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            owner.cancel()
            assertFalse(owner.isCompleted)
            assertEquals(OemCaptureResult.BUSY,
                captureOemLogcatFor(0L, { error("Overlapping START") }, { error("Overlapping STOP") }))
            exportReply.complete(Unit)
            owner.join()
            assertTrue(owner.isCancelled)
            assertEquals(1, stops)
            assertEquals(1, exports)
            assertEquals(OemCaptureResult.STOPPED, captureOemLogcatFor(0L, { true }, { true }))
        } finally {
            exportReply.complete(Unit)
            owner.cancelAndJoin()
        }
    }

    @Test fun throwingStartReleasesAdmissionWithoutCallingStop() = runBlocking {
        val failure = IllegalStateException("START failed")
        val actual = runCatching {
            captureOemLogcatFor(0L, { throw failure }, { error("Rejected START cannot STOP") })
        }.exceptionOrNull()
        assertEquals(failure.javaClass, actual?.javaClass)
        assertEquals(failure.message, actual?.message)
        assertEquals(OemCaptureResult.STOPPED, captureOemLogcatFor(0L, { true }, { true }))
    }

    @Test fun throwingExportReleasesAdmissionAfterStoppingOnce() = runBlocking {
        val failure = IllegalStateException("Export failed")
        var stops = 0
        val actual = runCatching {
            captureOemLogcatFor(0L, { true }, { stops++; true }, afterStop = { throw failure })
        }.exceptionOrNull()
        assertEquals(failure.javaClass, actual?.javaClass)
        assertEquals(failure.message, actual?.message)
        assertEquals(1, stops)
        assertEquals(OemCaptureResult.STOPPED, captureOemLogcatFor(0L, { true }, { true }))
    }

    @Test fun missingStopCallbackDoesNotHoldCleanupForever() = runBlocking {
        assertEquals(OemCaptureResult.STOP_FAILED, withTimeout(3_000L) {
            captureOemLogcatFor(0L, { true }, { awaitCancellation() })
        })
    }
}
