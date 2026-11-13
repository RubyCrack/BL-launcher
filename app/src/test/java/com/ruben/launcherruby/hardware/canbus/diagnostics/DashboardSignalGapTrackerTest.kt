package com.ruben.launcherruby.hardware.canbus.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardSignalGapTrackerTest {

    @Test
    fun startsGapAtExactThresholdAndDoesNotRepeatIt() {
        val tracker = DashboardSignalGapTracker()
        tracker.startSession(token = 1L, sessionStartElapsedMs = 1_000L)

        assertTrue(tracker.check(token = 1L, nowElapsedMs = 5_999L).isEmpty())
        val started = tracker.check(token = 1L, nowElapsedMs = 6_000L)
        assertEquals(1, started.size)
        assertTrue(started.single().contains("origin=session_start"))
        assertTrue(started.single().contains("sinceSessionStartMs=5000"))
        assertTrue(started.single().contains("gapAgeMs=5000"))
        assertTrue(tracker.check(token = 1L, nowElapsedMs = 8_000L).isEmpty())
    }

    @Test
    fun coldStartAbsenceRecoversWithDurationAndFirstCallbackTiming() {
        val tracker = DashboardSignalGapTracker()
        tracker.startSession(token = 2L, sessionStartElapsedMs = 10_000L)

        assertEquals(1, tracker.check(token = 2L, nowElapsedMs = 15_000L).size)
        val recovered = tracker.onDashboardCallback(token = 2L, callbackElapsedMs = 16_250L)

        val end = recovered.single { it.startsWith("DASHBOARD_SIGNAL_GAP_END") }
        assertTrue(end.contains("origin=session_start"))
        assertTrue(end.contains("durationMs=6250"))
        assertTrue(end.contains("sinceSessionStartMs=6250"))
        val first = recovered.single { it.startsWith("DASHBOARD_SIGNAL_FIRST_CALLBACK") }
        assertTrue(first.contains("timeToFirstCallbackMs=6250"))
        assertTrue(first.contains("deviceUptimeMs=16250"))
        assertTrue(tracker.check(token = 2L, nowElapsedMs = 17_000L).isEmpty())
    }

    @Test
    fun laterGapUsesLastCallbackAsOriginAndRecoversOnce() {
        val tracker = DashboardSignalGapTracker()
        tracker.startSession(token = 3L, sessionStartElapsedMs = 2_000L)
        tracker.onDashboardCallback(token = 3L, callbackElapsedMs = 2_500L)

        assertTrue(tracker.check(token = 3L, nowElapsedMs = 7_499L).isEmpty())
        val started = tracker.check(token = 3L, nowElapsedMs = 7_500L)
        assertEquals(1, started.size)
        assertTrue(started.single().contains("origin=last_callback"))
        assertTrue(started.single().contains("sinceSessionStartMs=5500"))

        val recovered = tracker.onDashboardCallback(token = 3L, callbackElapsedMs = 8_000L)
        val end = recovered.single { it.startsWith("DASHBOARD_SIGNAL_GAP_END") }
        assertTrue(end.contains("origin=last_callback"))
        assertTrue(end.contains("durationMs=5500"))
        assertTrue(end.contains("sinceSessionStartMs=6000"))
        assertTrue(tracker.onDashboardCallback(token = 3L, callbackElapsedMs = 8_100L)
            .none { it.startsWith("DASHBOARD_SIGNAL_GAP_END") })
    }

    @Test
    fun callbackCanObserveAndRecoverGapBeforePeriodicCheck() {
        val tracker = DashboardSignalGapTracker()
        tracker.startSession(token = 4L, sessionStartElapsedMs = 100L)

        val events = tracker.onDashboardCallback(token = 4L, callbackElapsedMs = 6_100L)

        assertEquals(1, events.count { it.startsWith("DASHBOARD_SIGNAL_GAP_START") })
        val end = events.single { it.startsWith("DASHBOARD_SIGNAL_GAP_END") }
        assertTrue(end.contains("durationMs=6000"))
        assertTrue(events.any { it.startsWith("DASHBOARD_SIGNAL_FIRST_CALLBACK") })
        assertTrue(tracker.check(token = 4L, nowElapsedMs = 6_100L).isEmpty())
    }

    @Test
    fun restartAndStopIgnoreStaleTokenWork() {
        val tracker = DashboardSignalGapTracker()
        tracker.startSession(token = 5L, sessionStartElapsedMs = 100L)
        tracker.stopSession(token = 5L)
        tracker.startSession(token = 6L, sessionStartElapsedMs = 9_000L)

        assertTrue(tracker.check(token = 5L, nowElapsedMs = 20_000L).isEmpty())
        assertTrue(tracker.onDashboardCallback(token = 5L, callbackElapsedMs = 20_000L).isEmpty())
        assertTrue(tracker.stopSession(token = 5L).isEmpty())
        assertEquals(1, tracker.check(token = 6L, nowElapsedMs = 14_000L).size)

        tracker.stopSession(token = 6L)
        assertTrue(tracker.check(token = 6L, nowElapsedMs = 20_000L).isEmpty())
    }

    @Test
    fun callbacksBeforeThresholdStayHealthyAndDoNotCreateGapEvents() {
        val tracker = DashboardSignalGapTracker()
        tracker.startSession(token = 7L, sessionStartElapsedMs = 1_000L)

        val first = tracker.onDashboardCallback(token = 7L, callbackElapsedMs = 4_000L)
        assertEquals(1, first.size)
        assertTrue(first.single().startsWith("DASHBOARD_SIGNAL_FIRST_CALLBACK"))
        assertTrue(tracker.check(token = 7L, nowElapsedMs = 8_999L).isEmpty())
        assertTrue(tracker.onDashboardCallback(token = 7L, callbackElapsedMs = 8_999L).isEmpty())
        assertTrue(tracker.check(token = 7L, nowElapsedMs = 13_998L).isEmpty())
        assertTrue(tracker.check(token = 7L, nowElapsedMs = 13_999L).single().contains("origin=last_callback"))
    }
}
