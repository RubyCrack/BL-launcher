package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupTimelineTest {

    @Test
    fun `first milestone timestamp wins`() {
        val timeline = StartupTimeline()

        assertTrue(timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L))
        assertFalse(timeline.record(StartupMilestone.PROCESS_STARTED, 9_000_000L))

        assertEquals(
            1_000_000L,
            timeline.snapshot().timestampNanos(StartupMilestone.PROCESS_STARTED)
        )
    }

    @Test
    fun `elapsed time uses process start even when callbacks arrive out of order`() {
        val timeline = StartupTimeline()

        timeline.record(StartupMilestone.HOME_STARTED, 8_000_000L)
        timeline.record(StartupMilestone.PROCESS_STARTED, 3_000_000L)

        assertEquals(
            5.0,
            timeline.snapshot().elapsedMillis(StartupMilestone.HOME_STARTED)!!,
            0.001
        )
    }

    @Test
    fun `elapsed time is absent without process origin`() {
        val timeline = StartupTimeline()

        timeline.record(StartupMilestone.HOME_STARTED, 8_000_000L)

        assertNull(timeline.snapshot().elapsedMillis(StartupMilestone.HOME_STARTED))
    }

    @Test
    fun `operational is timestamped by final exact prerequisite`() {
        val timeline = StartupTimeline()
        timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
        timeline.record(StartupMilestone.DEFERRED_CLIENTS_READY, 8_000_000L)
        timeline.record(StartupMilestone.DASHBOARD_READY, 3_000_000L)
        timeline.record(StartupMilestone.MAP_INITIALIZED, 6_000_000L)
        timeline.record(StartupMilestone.POST_FRAME_WORK_READY, 7_000_000L)
        timeline.record(StartupMilestone.FIRST_FRAME_PRESENTED, 5_000_000L)

        assertEquals(
            8_000_000L,
            timeline.snapshot().timestampNanos(StartupMilestone.OPERATIONAL)
        )
    }

    @Test
    fun `estimated first frame does not make startup operational`() {
        val timeline = completeExceptForFirstFrame()

        timeline.record(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED, 5_000_000L)

        assertNull(timeline.snapshot().timestampNanos(StartupMilestone.OPERATIONAL))
    }

    @Test
    fun `operational cannot be recorded directly`() {
        val timeline = StartupTimeline()

        assertFalse(timeline.record(StartupMilestone.OPERATIONAL, 5_000_000L))
        assertNull(timeline.snapshot().timestampNanos(StartupMilestone.OPERATIONAL))
    }

    @Test
    fun `stage milestones are reported explicitly`() {
        val timeline = StartupTimeline()
        timeline.record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
        timeline.record(StartupMilestone.HOME_ESSENTIALS_READY, 4_000_000L)

        val lines = StartupTimelineReport.lines(timeline.snapshot())

        assertTrue(lines.contains("home_essentials_ready=3.0ms"))
        assertTrue(lines.contains("secondary_startup_released=missing"))
        assertTrue(lines.contains("permission_flow_ready=missing"))
        assertTrue(lines.contains("decorative_startup_ready=missing"))
    }

    private fun completeExceptForFirstFrame() = StartupTimeline().apply {
        record(StartupMilestone.PROCESS_STARTED, 1_000_000L)
        record(StartupMilestone.DASHBOARD_READY, 3_000_000L)
        record(StartupMilestone.MAP_INITIALIZED, 6_000_000L)
        record(StartupMilestone.POST_FRAME_WORK_READY, 7_000_000L)
        record(StartupMilestone.DEFERRED_CLIENTS_READY, 8_000_000L)
    }
}
