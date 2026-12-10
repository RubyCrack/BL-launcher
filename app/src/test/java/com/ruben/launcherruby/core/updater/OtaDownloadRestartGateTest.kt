package com.ruben.launcherruby.core.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaDownloadRestartGateTest {
    private val attempt = OtaDownloadAttempt("digest", 1L)

    @Test fun immediateResumeStartsOnceAfterCancelledRunCloses() {
        val gate = OtaDownloadRestartGate()
        val retry = attempt.copy(generation = 2L)
        gate.onStartWhileActive(attempt, OtaState.Phase.PAUSED)
        gate.onStartWhileActive(retry, OtaState.Phase.PAUSED)

        assertEquals(retry, gate.take())
        assertNull(gate.take())
    }

    @Test fun retryAfterErrorWaitsForOldJobToClose() {
        val gate = OtaDownloadRestartGate()
        gate.onStartWhileActive(attempt, OtaState.Phase.ERROR)

        assertEquals(attempt, gate.take())
    }

    @Test fun availablePhaseRestartWaitIsQueuedAndTakenOnce() {
        val gate = OtaDownloadRestartGate()
        assertTrue(gate.onStartWhileActive(attempt, OtaState.Phase.AVAILABLE))
        assertEquals(attempt, gate.take())
        assertNull(gate.take())
    }

    @Test fun readyAndDownloadingPhasesDoNotQueueRestart() {
        val gate = OtaDownloadRestartGate()
        assertFalse(gate.onStartWhileActive(attempt, OtaState.Phase.READY))
        assertFalse(gate.onStartWhileActive(attempt, OtaState.Phase.DOWNLOADING))
        assertNull(gate.take())
    }
}
