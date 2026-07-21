package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertTrue
import org.junit.Test

class StartupTimelineReportTest {

    @Test
    fun `complete report identifies exact frame and operational duration`() {
        val lines = StartupTimelineReport.lines(completeTimeline().snapshot())

        assertTrue(lines.contains("firstFrameSource=exact"))
        assertTrue(lines.contains("operationalMs=7.0"))
        assertTrue(lines.contains("home_started=2.0ms"))
        assertTrue(lines.contains("first_frame_presented_estimated=missing"))
    }

    @Test
    fun `incomplete report exposes estimated frame and missing operational time`() {
        val timeline = StartupTimeline()
        timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
        timeline.record(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED, 4_000_000L)

        val lines = StartupTimelineReport.lines(timeline.snapshot())

        assertTrue(lines.contains("firstFrameSource=estimated"))
        assertTrue(lines.contains("operationalMs=incomplete"))
        assertTrue(lines.contains("home_started=missing"))
        assertTrue(lines.contains("first_frame_presented_estimated=3.0ms"))
    }

    @Test
    fun `report does not invent elapsed time without process origin`() {
        val timeline = StartupTimeline()
        timeline.record(StartupMilestone.HOME_STARTED, 3_000_000L)

        val lines = StartupTimelineReport.lines(timeline.snapshot())

        assertTrue(lines.contains("home_started=n/a"))
        assertTrue(lines.contains("process_started=missing"))
    }

    private fun completeTimeline() = StartupTimeline().apply {
        record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
        record(StartupMilestone.HOME_STARTED, 3_000_000L)
        record(StartupMilestone.DASHBOARD_READY, 4_000_000L)
        record(StartupMilestone.FIRST_FRAME_PRESENTED, 5_000_000L)
        record(StartupMilestone.MAP_INITIALIZED, 6_000_000L)
        record(StartupMilestone.POST_FRAME_WORK_READY, 7_000_000L)
        record(StartupMilestone.DEFERRED_CLIENTS_READY, 8_000_000L)
    }
}
