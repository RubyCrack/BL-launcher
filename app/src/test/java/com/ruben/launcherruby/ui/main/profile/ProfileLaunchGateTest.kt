package com.ruben.launcherruby.ui.main.profile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileLaunchGateTest {
    @Test
    fun activeResumedSelectionCanLaunch() {
        val gate = ProfileLaunchGate()
        val token = gate.beginSelection()

        assertTrue(gate.canLaunch(token, true, false, false, true))
    }

    @Test
    fun pausedActivityCannotLaunch() {
        val gate = ProfileLaunchGate()
        val token = gate.beginSelection()

        assertFalse(gate.canLaunch(token, false, false, false, true))
    }

    @Test
    fun finishingActivityCannotLaunch() {
        val gate = ProfileLaunchGate()
        val token = gate.beginSelection()

        assertFalse(gate.canLaunch(token, true, true, false, true))
    }

    @Test
    fun destroyedActivityCannotLaunch() {
        val gate = ProfileLaunchGate()
        val token = gate.beginSelection()

        assertFalse(gate.canLaunch(token, true, false, true, true))
    }

    @Test
    fun cancelledSelectionCannotLaunch() {
        val gate = ProfileLaunchGate()
        val token = gate.beginSelection()

        assertFalse(gate.canLaunch(token, true, false, false, false))
    }

    @Test
    fun cancellationInvalidatesPendingSelection() {
        val gate = ProfileLaunchGate()
        val token = gate.beginSelection()

        gate.cancelSelection()

        assertFalse(gate.canLaunch(token, true, false, false, true))
    }

    @Test
    fun reselectionInvalidatesPreviousSelection() {
        val gate = ProfileLaunchGate()
        val staleToken = gate.beginSelection()
        val currentToken = gate.beginSelection()

        assertFalse(gate.canLaunch(staleToken, true, false, false, true))
        assertTrue(gate.canLaunch(currentToken, true, false, false, true))
    }
}
