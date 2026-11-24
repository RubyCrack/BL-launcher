package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupMapTraceTest {

    @Test
    fun phaseTimestampsAreFirstWriteWins() {
        val trace = StartupMapTrace()

        assertTrue(trace.recordPhase(StartupMapPhase.DEFERRED, 100L))
        assertFalse(trace.recordPhase(StartupMapPhase.DEFERRED, 900L))

        assertEquals(100L, trace.snapshot().phaseAtMs(StartupMapPhase.DEFERRED))
    }

    @Test
    fun captureChangesFromFastToStabilizationCadence() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)

        assertTrue(trace.isCapturing())
        assertEquals(StartupMapTraceState.CAPTURING, trace.snapshot().state)
        assertEquals(250L, trace.nextDelayMs(1_000L))

        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)

        assertEquals(StartupMapTraceState.STABILIZING, trace.snapshot().state)
        assertEquals(1_000L, trace.nextDelayMs(2_000L))
        assertTrue(trace.advanceTime(17_000L))
        assertEquals(StartupMapTraceState.STABILIZED, trace.snapshot().state)
        assertEquals(2_000L, trace.snapshot().phaseAtMs(StartupMapPhase.MAP_LOADED))
        assertEquals(17_000L, trace.snapshot().phaseAtMs(StartupMapPhase.STABILIZED))
        assertFalse(trace.isCapturing())
        assertNull(trace.nextDelayMs(17_000L))
    }

    @Test
    fun captureTimesOutWithoutMapLoaded() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)

        assertFalse(trace.advanceTime(20_999L))
        assertTrue(trace.advanceTime(21_000L))

        assertEquals(StartupMapTraceState.INCOMPLETE, trace.snapshot().state)
        assertNull(trace.nextDelayMs(21_000L))
    }

    @Test
    fun sampleBufferKeepsFirstColdTraceBounded() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)

        repeat(200) { index -> trace.recordSample(raw(atMs = 1_000L + index)) }

        val samples = trace.snapshot().samples
        assertEquals(128, samples.size)
        assertEquals(1_000L, samples.first().atMs)
        assertEquals(1_127L, samples.last().atMs)
    }

    @Test
    fun samplesDeriveCounterDeltasAndUseCurrentPhase() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordSample(raw(atMs = 1_000L, gc = 4L, over33 = 2L, over100 = 1L))
        trace.recordPhase(StartupMapPhase.MAP_VIEW_CREATE_START, 1_100L)
        trace.recordSample(raw(atMs = 1_250L, gc = 6L, over33 = 5L, over100 = 2L))

        val sample = trace.snapshot().samples.last()
        assertEquals(StartupMapPhase.MAP_VIEW_CREATE_START, sample.phase)
        assertEquals(2L, sample.gcDelta)
        assertEquals(3L, sample.frameOver33Delta)
        assertEquals(1L, sample.frameOver100Delta)
    }

    @Test
    fun sampleUsesPhaseActiveAtItsTimestampInsteadOfLatestRecordedPhase() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.MAP_VIEW_CREATE_START, 1_200L)

        trace.recordSample(raw(atMs = 1_100L))

        assertEquals(StartupMapPhase.INFLATE_START, trace.snapshot().samples.single().phase)
    }

    @Test
    fun delayedFirstSampleKeepsGcAndFrameDeltasFromSynchronousBaseline() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordCounterBaseline(
            atMs = 1_000L,
            gcCount = 4L,
            frameOver33Count = 2L,
            frameOver100Count = 1L
        )

        trace.recordSample(raw(atMs = 2_000L, gc = 7L, over33 = 6L, over100 = 3L))

        val sample = trace.snapshot().samples.single()
        assertEquals(3L, sample.gcDelta)
        assertEquals(4L, sample.frameOver33Delta)
        assertEquals(2L, sample.frameOver100Delta)
    }

    @Test
    fun pssSamplingIsLimitedToOneSecondCadence() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)

        assertTrue(trace.shouldReadPss(1_000L))
        trace.recordSample(raw(atMs = 1_000L, pss = 10_000L))
        assertFalse(trace.shouldReadPss(1_999L))
        assertTrue(trace.shouldReadPss(2_000L))
    }

    @Test
    fun terminalStatesStopCaptureAndCannotBeOverwritten() {
        val unavailable = StartupMapTrace()
        unavailable.recordPhase(StartupMapPhase.UNAVAILABLE, 500L)
        unavailable.recordPhase(StartupMapPhase.INFLATE_START, 600L)
        assertEquals(StartupMapTraceState.UNAVAILABLE, unavailable.snapshot().state)
        assertNull(unavailable.nextDelayMs(600L))

        val failed = StartupMapTrace()
        failed.recordPhase(StartupMapPhase.INFLATE_START, 500L)
        failed.recordPhase(StartupMapPhase.FAILED, 600L, "IllegalStateException")
        assertEquals(StartupMapTraceState.FAILED, failed.snapshot().state)
        assertEquals("IllegalStateException", failed.snapshot().failureClass)

        val cancelled = StartupMapTrace()
        cancelled.recordPhase(StartupMapPhase.INFLATE_START, 500L)
        cancelled.cancel(600L)
        assertEquals(StartupMapTraceState.INCOMPLETE, cancelled.snapshot().state)
    }

    @Test
    fun cancelBeforeMapSchedulingLeavesFirstRealHomeEligible() {
        val trace = StartupMapTrace()

        trace.cancel(600L)

        assertEquals(StartupMapTraceState.WAITING, trace.snapshot().state)
        assertTrue(trace.recordPhase(StartupMapPhase.DEFERRED, 700L))
        assertTrue(trace.recordPhase(StartupMapPhase.INFLATE_START, 800L))
        assertEquals(StartupMapTraceState.CAPTURING, trace.snapshot().state)
    }

    @Test
    fun samplerFailureStopsCaptureWithSanitizedClass() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)

        trace.recordSamplingFailure(1_250L, IllegalArgumentException("private details"))

        assertEquals(StartupMapTraceState.FAILED, trace.snapshot().state)
        assertEquals("IllegalArgumentException", trace.snapshot().failureClass)
        assertFalse(trace.isCapturing())
    }

    @Test
    fun droppedSamplesDoNotMutatePssCadenceOrEarlyPhaseFallback() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.MAP_VIEW_CREATE_START, 1_500L)
        trace.recordSample(raw(atMs = 900L, pss = 5_000L))
        assertEquals(StartupMapPhase.DEFERRED, trace.snapshot().samples.single().phase)

        repeat(StartupMapTrace.MAX_SAMPLES - 1) { index ->
            assertTrue(trace.recordSample(raw(atMs = 1_000L + index)))
        }
        assertFalse(trace.shouldReadPss(1_899L))
        assertFalse(trace.recordSample(raw(atMs = 2_500L, pss = 9_999L)))
        assertTrue(trace.shouldReadPss(2_500L))
        assertEquals(1, trace.snapshot().droppedSamples)
    }

    private fun raw(
        atMs: Long,
        pss: Long? = null,
        gc: Long = 0L,
        over33: Long = 0L,
        over100: Long = 0L
    ) = StartupMapRawSample(
        atMs = atMs,
        javaUsedKb = 1_000L,
        javaCapacityKb = 2_000L,
        nativeAllocatedKb = 500L,
        pssKb = pss,
        gcCount = gc,
        frameOver33Count = over33,
        frameOver100Count = over100,
        activity = "Home"
    )
}
