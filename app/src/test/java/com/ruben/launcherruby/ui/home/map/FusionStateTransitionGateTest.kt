package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.features.maps.location.FusionState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FusionStateTransitionGateTest {

    @Test
    fun firstStateIsReported() {
        val gate = FusionStateTransitionGate()

        assertTrue(gate.shouldReport(FusionState.GPS_RELIABLE))
    }

    @Test
    fun repeatedStateIsSuppressed() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.PREDICTING)

        assertFalse(gate.shouldReport(FusionState.PREDICTING))
    }

    @Test
    fun changedStateIsReported() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.GPS_RELIABLE)

        assertTrue(gate.shouldReport(FusionState.GPS_WEAK))
    }

    @Test
    fun resetMakesCurrentStateReportableAgain() {
        val gate = FusionStateTransitionGate()
        gate.shouldReport(FusionState.NO_POSITION)
        gate.reset()

        assertTrue(gate.shouldReport(FusionState.NO_POSITION))
    }
}
