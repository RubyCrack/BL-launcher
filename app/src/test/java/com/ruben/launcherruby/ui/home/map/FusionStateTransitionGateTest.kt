package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.features.maps.location.FusionState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionStateTransitionGateTest {

    @Test
    fun firstStateIsReported() {
        val gate = FusionStateTransitionGate()

        assertTrue(gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 1_000L))
    }

    @Test
    fun repeatedStateIsSuppressed() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 1_000L)

        assertFalse(gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 2_000L))
    }

    @Test
    fun changedStateIsReported() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 1_000L)

        assertTrue(gate.shouldReport(FusionState.GPS_WEAK, nowMs = 2_000L))
    }

    @Test
    fun resetMakesCurrentStateReportableAgain() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 1_000L)
        gate.reset()

        assertTrue(gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 2_000L))
    }

    @Test
    fun transientPredictionIsNotReported() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 1_000L)

        assertFalse(gate.shouldReport(FusionState.PREDICTING, nowMs = 1_100L))
        assertFalse(gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 2_000L))
    }

    @Test
    fun sustainedPredictionIsReportedOnce() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 1_000L)

        assertFalse(gate.shouldReport(FusionState.PREDICTING, nowMs = 1_100L))
        assertTrue(gate.shouldReport(FusionState.PREDICTING, nowMs = 2_600L))
        assertFalse(gate.shouldReport(FusionState.PREDICTING, nowMs = 3_000L))
    }

    @Test
    fun stationaryHoldMustPersistBeforeReporting() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.GPS_RELIABLE, nowMs = 1_000L)

        assertFalse(gate.shouldReport(FusionState.NO_POSITION, nowMs = 1_100L))
        assertTrue(gate.shouldReport(FusionState.NO_POSITION, nowMs = 2_600L))
    }
}
