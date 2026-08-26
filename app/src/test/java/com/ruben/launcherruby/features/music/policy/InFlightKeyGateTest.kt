package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InFlightKeyGateTest {

    @Test
    fun `duplicate key is rejected until the current work finishes`() {
        val gate = InFlightKeyGate<String>()

        assertTrue(gate.acquire("com.spotify.music"))
        assertFalse(gate.acquire("com.spotify.music"))

        gate.release("com.spotify.music")

        assertTrue(gate.acquire("com.spotify.music"))
    }

    @Test
    fun `different keys can run concurrently`() {
        val gate = InFlightKeyGate<String>()

        assertTrue(gate.acquire("com.spotify.music"))
        assertTrue(gate.acquire("deezer.android.app"))
    }

    @Test
    fun `clear permits a fresh request for every key`() {
        val gate = InFlightKeyGate<String>()
        gate.acquire("com.spotify.music")
        gate.acquire("deezer.android.app")

        gate.clear()

        assertTrue(gate.acquire("com.spotify.music"))
        assertTrue(gate.acquire("deezer.android.app"))
    }
}
