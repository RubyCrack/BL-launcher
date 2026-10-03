package com.ruben.launcherruby.core.diagnostics.recording

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticRecordingPolicyTest {

    @Test fun combinedOwnerStopsBothEvenDuringPartialStart() {
        assertEquals(DiagnosticRecordingPolicy.Action.STOP_COMBINED,
            DiagnosticRecordingPolicy.next(false, true, false, combinedOwned = true))
        assertEquals(DiagnosticRecordingPolicy.Action.IGNORE,
            DiagnosticRecordingPolicy.next(true, true, true, combinedOwned = true))
    }

    @Test fun offStartsCanOnly() {
        assertEquals(
            DiagnosticRecordingPolicy.Action.START_CAN,
            DiagnosticRecordingPolicy.next(canActive = false, perfActive = false, handoffInProgress = false)
        )
    }

    @Test fun canStopsAndExportsBeforePerformance() {
        assertEquals(
            DiagnosticRecordingPolicy.Action.STOP_CAN_THEN_START_PERF,
            DiagnosticRecordingPolicy.next(canActive = true, perfActive = false, handoffInProgress = false)
        )
    }

    @Test fun performanceStopsWithoutStartingCan() {
        assertEquals(
            DiagnosticRecordingPolicy.Action.STOP_PERF,
            DiagnosticRecordingPolicy.next(canActive = false, perfActive = true, handoffInProgress = false)
        )
    }

    @Test fun handoffIgnoresAdditionalTaps() {
        assertEquals(
            DiagnosticRecordingPolicy.Action.IGNORE,
            DiagnosticRecordingPolicy.next(canActive = false, perfActive = false, handoffInProgress = true)
        )
    }
}
