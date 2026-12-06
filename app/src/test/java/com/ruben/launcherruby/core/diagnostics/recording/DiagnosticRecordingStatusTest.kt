package com.ruben.launcherruby.core.diagnostics.recording

import com.ruben.launcherruby.ui.views.SafeRouteLogBadgeState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRecordingStatusTest {

    @Test
    fun standaloneObdSetsRunningActiveLabelAndResolvesObdBadge() {
        val status = DiagnosticRecordingStatus(obdSessionId = "obd-1")

        assertTrue(status.obdActive)
        assertTrue(status.running)
        assertFalse(status.busy)
        assertFalse(status.canStartNew)
        assertTrue(status.canStop)
        assertFalse(status.canRetryExports)
        assertEquals("OBD", status.activeLabel)

        val badge = SafeRouteLogBadgeState.resolve(status)
        assertEquals("OBD REC", badge.label)
        assertEquals(SafeRouteLogBadgeState.Tone.Active, badge.tone)
    }

    @Test
    fun stoppingCombinedDisablesStopAndMarksBusy() {
        val session = DiagnosticSessionContext("s1", 100L, DiagnosticSessionContext.Mode.COMBINED)
        val status = DiagnosticRecordingStatus(
            combined = CombinedRecordingCoordinator.State(
                phase = CombinedRecordingCoordinator.Phase.STOPPING,
                session = session
            )
        )

        assertTrue(status.running)
        assertTrue(status.busy)
        assertFalse(status.canStartNew)
        assertFalse(status.canStop)
        assertEquals(CombinedRecordingCoordinator.Phase.STOPPING, status.combinedPhase)
        assertEquals("CAN + Rendimiento", status.activeLabel)
    }

    @Test
    fun transitionCoordinatorStopsStandaloneObdWhenStopAllRequested() {
        val port = mockk<RecordingTransitionCoordinator.Port>(relaxed = true)
        every { port.snapshot() } returns RecordingTransitionCoordinator.Snapshot(obdSessionId = "obd-9")
        val coordinator = RecordingTransitionCoordinator(port)

        val result = coordinator.request(RecordingTransitionCoordinator.Target.STOP_ALL, needsPermission = false)

        assertEquals(RecordingTransitionCoordinator.Result.STARTED, result)
        verify(exactly = 1) { port.stopAll() }
    }
}
