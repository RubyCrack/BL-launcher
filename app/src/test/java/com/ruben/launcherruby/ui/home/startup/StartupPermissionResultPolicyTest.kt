package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupPermissionResultPolicyTest {

    @Test
    fun allGrantedAllowsFollowUp() {
        val result = StartupPermissionResultPolicy.fromGrantResults(intArrayOf(0, 0))

        assertEquals(StartupPermissionResult.GRANTED, result)
        assertTrue(StartupPermissionResultPolicy.allowsFollowUpPrompt(result))
    }

    @Test
    fun partialOrEmptyResultIsDenied() {
        assertEquals(
            StartupPermissionResult.DENIED,
            StartupPermissionResultPolicy.fromGrantResults(intArrayOf(0, -1))
        )
        assertEquals(
            StartupPermissionResult.DENIED,
            StartupPermissionResultPolicy.fromGrantResults(intArrayOf())
        )
    }

    @Test
    fun deniedAndSkippedDoNotAllowFollowUp() {
        assertFalse(
            StartupPermissionResultPolicy.allowsFollowUpPrompt(StartupPermissionResult.DENIED)
        )
        assertFalse(
            StartupPermissionResultPolicy.allowsFollowUpPrompt(StartupPermissionResult.SKIPPED)
        )
    }

    @Test
    fun audioPromptGateSuppressesEveryCallerUntilStartupAllowsIt() {
        val gate = StartupPermissionFollowUpGate()

        assertFalse(gate.canRequestAudioPermission())
        gate.onPermissionResult(StartupPermissionResult.SKIPPED)
        assertFalse(gate.canRequestAudioPermission())
        gate.onPermissionResult(StartupPermissionResult.DENIED)
        assertFalse(gate.canRequestAudioPermission())
        gate.onPermissionResult(StartupPermissionResult.GRANTED)
        assertTrue(gate.canRequestAudioPermission())
    }

    @Test
    fun audioPromptGateRestoresPersistedDecisionAfterRecreation() {
        val gate = StartupPermissionFollowUpGate()

        gate.restoreFollowUpAllowed(false)
        assertFalse(gate.canRequestAudioPermission())
        gate.restoreFollowUpAllowed(true)

        assertTrue(gate.canRequestAudioPermission())
    }
}
