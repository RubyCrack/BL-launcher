package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InFlightKeyGateTest {

    @Test
    fun `duplicate key is rejected until the current work finishes`() {
        val gate = InFlightKeyGate<String>()

        val lease = gate.acquire("com.spotify.music")!!
        assertNull(gate.acquire("com.spotify.music"))

        gate.release(lease)

        assertNotNull(gate.acquire("com.spotify.music"))
    }

    @Test
    fun `different keys can run concurrently`() {
        val gate = InFlightKeyGate<String>()

        assertNotNull(gate.acquire("com.spotify.music"))
        assertNotNull(gate.acquire("deezer.android.app"))
    }

    @Test
    fun `clear permits a fresh request for every key`() {
        val gate = InFlightKeyGate<String>()
        val stale = gate.acquire("com.spotify.music")!!
        gate.acquire("deezer.android.app")

        gate.clear()
        val current = gate.acquire("com.spotify.music")!!
        gate.release(stale)

        assertTrue(gate.isCurrent(current))
        assertNull(gate.acquire("com.spotify.music"))
        assertNotNull(gate.acquire("deezer.android.app"))
    }
}
