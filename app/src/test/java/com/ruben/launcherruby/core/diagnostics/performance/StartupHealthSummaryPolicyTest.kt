package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupHealthSummaryPolicyTest {

    @Test
    fun completeFastStartupIsHealthy() {
        val summary = StartupHealthSummaryPolicy.resolve(
            timeline(firstFrameMs = 800, essentialsMs = 1_400, mapMs = 2_200).snapshot()
        )

        assertEquals(StartupHealthStatus.HEALTHY, summary.status)
        assertEquals(800.0, summary.firstFrameMs ?: -1.0, 0.01)
        assertTrue(summary.missingMilestones.isEmpty())
    }

    @Test
    fun anyCompletedPhaseAboveThresholdIsSlow() {
        listOf(
            timeline(firstFrameMs = 1_501, essentialsMs = 2_000, mapMs = 3_000),
            timeline(firstFrameMs = 1_000, essentialsMs = 2_501, mapMs = 3_000),
            timeline(firstFrameMs = 1_000, essentialsMs = 2_000, mapMs = 5_001)
        ).forEach { timeline ->
            assertEquals(
                StartupHealthStatus.SLOW,
                StartupHealthSummaryPolicy.resolve(timeline.snapshot()).status
            )
        }
    }

    @Test
    fun missingMilestoneWinsOverSlowClassification() {
        val timeline = StartupTimeline().apply {
            record(StartupMilestone.PROCESS_STARTED, nanos(0))
            record(StartupMilestone.FIRST_FRAME_PRESENTED, nanos(1_600))
            record(StartupMilestone.MAP_INITIALIZED, nanos(5_500))
        }

        val summary = StartupHealthSummaryPolicy.resolve(timeline.snapshot())

        assertEquals(StartupHealthStatus.INCOMPLETE, summary.status)
        assertEquals(
            listOf(StartupMilestone.HOME_ESSENTIALS_READY),
            summary.missingMilestones
        )
    }

    @Test
    fun estimatedFrameDoesNotReplaceRequiredExactFrame() {
        val timeline = StartupTimeline().apply {
            record(StartupMilestone.PROCESS_STARTED, nanos(0))
            record(StartupMilestone.FIRST_FRAME_PRESENTED_ESTIMATED, nanos(700))
            record(StartupMilestone.HOME_ESSENTIALS_READY, nanos(1_400))
            record(StartupMilestone.MAP_INITIALIZED, nanos(2_200))
        }

        val summary = StartupHealthSummaryPolicy.resolve(timeline.snapshot())

        assertEquals(StartupHealthStatus.INCOMPLETE, summary.status)
        assertEquals(
            listOf(StartupMilestone.FIRST_FRAME_PRESENTED),
            summary.missingMilestones
        )
    }

    @Test
    fun missingMapIsReportedAsIncomplete() {
        val timeline = StartupTimeline().apply {
            record(StartupMilestone.PROCESS_STARTED, nanos(0))
            record(StartupMilestone.FIRST_FRAME_PRESENTED, nanos(700))
            record(StartupMilestone.HOME_ESSENTIALS_READY, nanos(1_400))
        }

        val summary = StartupHealthSummaryPolicy.resolve(timeline.snapshot())

        assertEquals(StartupHealthStatus.INCOMPLETE, summary.status)
        assertEquals(
            listOf(StartupMilestone.MAP_INITIALIZED),
            summary.missingMilestones
        )
    }

    @Test fun submittedRequestsDoNotMeanServicesAreReady() {
        val pending = timeline(800, 1400, 2200).apply {
            record(StartupMilestone.DEFERRED_CLIENT_REQUESTS_SUBMITTED, nanos(2300))
        }
        val summary = StartupHealthSummaryPolicy.resolve(pending.snapshot())
        assertEquals(StartupHealthStatus.INCOMPLETE, summary.status)
        assertEquals(listOf(StartupMilestone.DEFERRED_CLIENTS_READY), summary.missingMilestones)
    }

    @Test fun deadlineProducesDegradedStatusWithoutAnOperationalMilestone() {
        val partial = timeline(800, 1400, 2200).apply {
            record(StartupMilestone.DEFERRED_CLIENT_REQUESTS_SUBMITTED, nanos(2300))
            record(StartupMilestone.DEFERRED_CLIENTS_DEGRADED, nanos(7300))
        }
        assertEquals(StartupHealthStatus.DEGRADED, StartupHealthSummaryPolicy.resolve(partial.snapshot()).status)
        assertEquals(null, partial.snapshot().timestampNanos(StartupMilestone.OPERATIONAL))
    }

    private fun timeline(
        firstFrameMs: Long,
        essentialsMs: Long,
        mapMs: Long
    ) = StartupTimeline().apply {
        record(StartupMilestone.PROCESS_STARTED, nanos(0))
        record(StartupMilestone.FIRST_FRAME_PRESENTED, nanos(firstFrameMs))
        record(StartupMilestone.HOME_ESSENTIALS_READY, nanos(essentialsMs))
        record(StartupMilestone.MAP_INITIALIZED, nanos(mapMs))
    }

    private companion object {
        fun nanos(milliseconds: Long): Long = milliseconds * 1_000_000L
    }
}
