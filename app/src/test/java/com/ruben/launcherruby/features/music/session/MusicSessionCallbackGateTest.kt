package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSessionCallbackGateTest {
    @Test
    fun callbackQueuedBeforeRestartIsRejected() {
        val gate = MusicSessionCallbackGate()

        val staleGeneration = gate.start()
        gate.stop()
        val activeGeneration = gate.start()

        assertFalse(gate.isCurrent(staleGeneration))
        assertTrue(gate.isCurrent(activeGeneration))
    }
}
