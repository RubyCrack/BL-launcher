package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsFrameLoadMonitorTest {

    @Test
    fun stoppedMonitorIgnoresFrames() {
        val monitor = SettingsFrameLoadMonitor()

        monitor.record(frameDurationNanos = 20_000_000L, gpuApproxNanos = 3_000_000L)

        assertNull(monitor.snapshot())
    }

    @Test
    fun activeWindowRecordsAndStopFreezesSnapshot() {
        val monitor = SettingsFrameLoadMonitor()
        val session = monitor.start(frameBudgetNanos = 16_666_667L)
        monitor.record(frameDurationNanos = 10_000_000L, gpuApproxNanos = 2_000_000L)
        monitor.record(frameDurationNanos = 20_000_000L, gpuApproxNanos = 4_000_000L)

        monitor.stop(session)
        monitor.record(frameDurationNanos = 30_000_000L, gpuApproxNanos = 9_000_000L)

        val snapshot = monitor.snapshot()!!
        assertEquals(2L, snapshot.frameCount)
        assertEquals(50.0, snapshot.jankPercent, 0.001)
        assertEquals(3.0, snapshot.avgGpuMs, 0.001)
    }

    @Test
    fun startingAgainDropsPreviousWindow() {
        val monitor = SettingsFrameLoadMonitor()
        monitor.start(frameBudgetNanos = 16_666_667L)
        monitor.record(frameDurationNanos = 20_000_000L, gpuApproxNanos = 6_000_000L)

        monitor.start(frameBudgetNanos = 16_666_667L)
        monitor.record(frameDurationNanos = 10_000_000L, gpuApproxNanos = 2_000_000L)

        val snapshot = monitor.snapshot()!!
        assertEquals(1L, snapshot.frameCount)
        assertEquals(0.0, snapshot.jankPercent, 0.001)
        assertEquals(2.0, snapshot.avgGpuMs, 0.001)
    }

    @Test
    fun staleStopCannotDisableANewerWindow() {
        val monitor = SettingsFrameLoadMonitor()
        val firstSession = monitor.start(frameBudgetNanos = 16_666_667L)
        val secondSession = monitor.start(frameBudgetNanos = 16_666_667L)

        monitor.stop(firstSession)

        assertEquals(true, monitor.isActive)
        monitor.stop(secondSession)
        assertEquals(false, monitor.isActive)
    }
}
