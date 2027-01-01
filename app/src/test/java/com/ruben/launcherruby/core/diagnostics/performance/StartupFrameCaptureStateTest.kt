package com.ruben.launcherruby.core.diagnostics.performance

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupFrameCaptureStateTest {

    @Test
    fun unavailableDurationDoesNotBecomeFirstFrameOrFinishStartupCapture() {
        val state = StartupFrameCaptureState()
        state.requestStop()
        assertNull(state.recordFrame(isHomeFrame = true) { -1L })
        assertTrue(state.snapshot().active)
        assertEquals(0L, state.snapshot().summary.total)
        assertEquals(12_000_000L, state.recordFrame(isHomeFrame = true) { 12_000_000L })
        assertFalse(state.snapshot().active)
        assertEquals(1L, state.snapshot().summary.total)
    }

    @Test
    fun `frame already recording completes before stop request and capture remains active`() {
        val state = StartupFrameCaptureState()
        val frameEntered = CountDownLatch(1)
        val releaseFrame = CountDownLatch(1)
        val requestStarted = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val frame = executor.submit<Long?> {
                state.recordFrame(isHomeFrame = true) {
                    frameEntered.countDown()
                    releaseFrame.await()
                    20_000_000L
                }
            }
            assertTrue(frameEntered.await(1, TimeUnit.SECONDS))

            val request = executor.submit {
                requestStarted.countDown()
                state.requestStop()
            }
            assertTrue(requestStarted.await(1, TimeUnit.SECONDS))
            assertThrows(TimeoutException::class.java) {
                request.get(100, TimeUnit.MILLISECONDS)
            }

            releaseFrame.countDown()
            assertEquals(20_000_000L, frame.get(1, TimeUnit.SECONDS) ?: -1L)
            request.get(1, TimeUnit.SECONDS)

            assertTrue(state.snapshot().active)
        } finally {
            releaseFrame.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `stop request is consumed after next home frame is counted`() {
        val state = StartupFrameCaptureState()
        state.recordFrame(isHomeFrame = true) { 15_000_000L }

        state.requestStop()
        assertTrue(state.snapshot().active)
        assertEquals(
            40_000_000L,
            state.recordFrame(isHomeFrame = true) { 40_000_000L }
        )

        val snapshot = state.snapshot()
        assertFalse(snapshot.active)
        assertEquals(2L, snapshot.summary.total)
        assertEquals(1L, snapshot.summary.over16)
        assertEquals(1L, snapshot.summary.over33)
        assertNull(state.recordFrame(isHomeFrame = true) { 60_000_000L })
    }

    @Test
    fun `non home frames neither count nor consume stop request`() {
        val state = StartupFrameCaptureState()
        state.requestStop()

        assertNull(state.recordFrame(isHomeFrame = false) { 200_000_000L })
        assertTrue(state.snapshot().active)
        assertEquals(0L, state.snapshot().summary.total)

        state.recordFrame(isHomeFrame = true) { 10_000_000L }

        assertFalse(state.snapshot().active)
        assertEquals(1L, state.snapshot().summary.total)
    }

    @Test
    fun `snapshot keeps summary and mark counters from one locked state`() {
        val state = StartupFrameCaptureState()
        state.recordFrame(isHomeFrame = true) { 120_000_000L }

        val snapshot = state.snapshot()

        assertEquals(1L, snapshot.summary.total)
        assertEquals(1L, snapshot.summary.over16)
        assertEquals(1L, snapshot.summary.over33)
        assertEquals(1L, snapshot.summary.over100)
        assertEquals(120_000_000L, snapshot.summary.worstNanos)
        assertEquals(snapshot.summary.over16, snapshot.markFrameOver16)
        assertEquals(snapshot.summary.over33, snapshot.markFrameOver33)
    }
}
