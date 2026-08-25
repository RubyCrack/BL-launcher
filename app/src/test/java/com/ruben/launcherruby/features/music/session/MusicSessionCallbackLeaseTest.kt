package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSessionCallbackLeaseTest {

    @Test
    fun callbackFromReplacedControllerIsRejected() {
        val gate = MusicSessionCallbackLeaseGate<String>()
        val spotify = gate.claim("spotify-token")

        val deezer = gate.claim("deezer-token")

        assertFalse(gate.isCurrent(spotify, "spotify-token"))
        assertTrue(gate.isCurrent(deezer, "deezer-token"))
    }

    @Test
    fun callbackQueuedBeforeRestartIsRejectedEvenForTheSameToken() {
        val gate = MusicSessionCallbackLeaseGate<String>()
        val beforeStop = gate.claim("same-token")
        gate.release()

        val afterRestart = gate.claim("same-token")

        assertFalse(gate.isCurrent(beforeStop, "same-token"))
        assertTrue(gate.isCurrent(afterRestart, "same-token"))
    }

    @Test
    fun releasedControllerCannotPublish() {
        val gate = MusicSessionCallbackLeaseGate<String>()
        val lease = gate.claim("spotify-token")

        gate.release()

        assertFalse(gate.isCurrent(lease, "spotify-token"))
    }
}
