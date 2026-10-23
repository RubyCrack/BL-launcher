package com.ruben.launcherruby.features.maps

import org.junit.Assert.*
import org.junit.Test

class MapDiagnosticsStateTest {
    @Test fun pendingEnvironmentDoesNotInventSuccessOrFailure() {
        val state = MapDiagnostics.State(environment = null, lastMapReadyAgeMs = null, lastError = null)
        assertTrue(state.isEnvironmentPending)
        assertFalse(state.usable)
        assertFalse(state.isApiKeyMissing)
        assertFalse(state.isPlayServicesUnavailable)
        assertFalse(state.isNetworkReportedUnavailable)
        assertEquals("UNKNOWN", state.playServicesStatus)
        assertEquals("UNKNOWN", MapDiagnostics.compactStatus(state))
        assertEquals("ERR, UNKNOWN", MapDiagnostics.compactStatus(state.copy(lastError = "SDK failure")))
    }

    @Test fun sampledEnvironmentReportsEveryCombinationWithoutLosingIndividualFailures() {
        for (key in listOf(false, true)) for (play in listOf(false, true)) for (network in listOf(false, true)) {
            val status = if (play) "OK" else "DISABLED"
            val state = MapDiagnostics.State(MapDiagnostics.Environment(key, play, status, network),
                lastMapReadyAgeMs = 10L, lastError = null)
            val label = "key=$key play=$play network=$network"
            assertFalse(label, state.isEnvironmentPending)
            assertEquals(label, !key, state.isApiKeyMissing)
            assertEquals(label, !play, state.isPlayServicesUnavailable)
            assertEquals(label, !network, state.isNetworkReportedUnavailable)
            assertEquals(label, key && play && network, state.usable)
            assertEquals(label, status, state.playServicesStatus)
            val issues = buildList {
                if (!key) add("KEY")
                if (!play) add("PLAY")
                if (!network) add("RED")
            }
            assertEquals(label, issues.joinToString(", ").ifEmpty { "OK" }, MapDiagnostics.compactStatus(state))
        }
    }
}
