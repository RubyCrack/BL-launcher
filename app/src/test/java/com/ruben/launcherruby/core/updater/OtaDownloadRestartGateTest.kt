package com.ruben.launcherruby.core.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtaDownloadRestartGateTest {
    @Test fun immediateResumeStartsOnceAfterCancelledRunCloses() {
        val gate = OtaDownloadRestartGate()
        gate.onStartWhileActive("digest", OtaState.Phase.PAUSED)
        gate.onStartWhileActive("digest", OtaState.Phase.PAUSED)

        assertEquals("digest", gate.takeAfterCompletion(OtaState.Phase.PAUSED))
        assertNull(gate.takeAfterCompletion(OtaState.Phase.PAUSED))
    }

    @Test fun duplicateInitialStartDoesNotQueueSecondDownload() {
        val gate = OtaDownloadRestartGate()
        gate.onStartWhileActive("digest", OtaState.Phase.AVAILABLE)

        assertNull(gate.takeAfterCompletion(OtaState.Phase.READY))
    }

    @Test fun retryAfterErrorWaitsForOldJobToClose() {
        val gate = OtaDownloadRestartGate()
        gate.onStartWhileActive("digest", OtaState.Phase.ERROR)

        assertEquals("digest", gate.takeAfterCompletion(OtaState.Phase.ERROR))
    }

    @Test fun completedVerificationCancelsPendingRestart() {
        val gate = OtaDownloadRestartGate()
        gate.onStartWhileActive("digest", OtaState.Phase.PAUSED)

        assertNull(gate.takeAfterCompletion(OtaState.Phase.READY))
        assertNull(gate.takeAfterCompletion(OtaState.Phase.PAUSED))
    }

    @Test fun availablePhaseRestartWaitIsQueuedAndClearReleasesIt() {
        val gate = OtaDownloadRestartGate()
        assertEquals(true, gate.onStartWhileActive("digest", OtaState.Phase.AVAILABLE))
        assertEquals("digest", gate.takeAfterCompletion(OtaState.Phase.AVAILABLE))
        assertEquals(false, gate.onStartWhileActive("digest", OtaState.Phase.DOWNLOADING))
        gate.onStartWhileActive("digest", OtaState.Phase.PAUSED)
        assertEquals("digest", gate.clear())
        assertNull(gate.clear())
    }
}
