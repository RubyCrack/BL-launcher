package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupStageMarkReportTest {

    @Test
    fun `keeps only startup stage marks and reports bounded frame deltas`() {
        val lines = StartupStageMarkReport.lines(
            originNanos = 1_000_000L,
            marks = listOf(
                StartupStageMark("unrelated", 2_000_000L, 0, 0),
                StartupStageMark("Home.startup.essentials.start", 3_000_000L, 1, 1),
                StartupStageMark("App.deferredClient.radio.end", 5_000_000L, 3, 2)
            )
        )

        assertEquals(2, lines.size)
        assertTrue(lines.first().contains("Home.startup.essentials.start"))
        assertTrue(lines.last().contains("framesOver33Delta=1"))
    }

    @Test
    fun `formats bounded automatic startup frame summary`() {
        val lines = StartupFrameSummaryReport.lines(
            StartupFrameSummary(
                total = 12,
                over16 = 4,
                over33 = 2,
                over100 = 1,
                worstNanos = 125_000_000L
            )
        )

        assertEquals(
            listOf("total=12 over16=4 over33=2 over100=1 worstMs=125.0"),
            lines
        )
    }

    @Test
    fun `frame capture stops only after home and clients settle`() {
        assertFalse(
            StartupFrameCapturePolicy.shouldStop(
                postFrameReady = true,
                deferredClientsSettled = false
            )
        )
        assertTrue(
            StartupFrameCapturePolicy.shouldStop(
                postFrameReady = true,
                deferredClientsSettled = true
            )
        )
    }
}
