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
        var stops = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            captureOemLogcatFor(60_000L, { suspendCoroutine { startReply = it } }, { stops++; true })
        }
        job.cancel()
        assertEquals(0, stops)
        startReply.resume(true)
        job.join()
        assertEquals(1, stops)
    }

    @Test fun missingStopCallbackDoesNotHoldCleanupForever() = runBlocking {
        assertEquals(OemCaptureResult.STOP_FAILED, withTimeout(3_000L) {
            captureOemLogcatFor(0L, { true }, { awaitCancellation() })
        })
    }
}
