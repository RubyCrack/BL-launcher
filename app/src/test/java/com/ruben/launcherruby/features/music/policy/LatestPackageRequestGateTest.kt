package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatestPackageRequestGateTest {

    @Test
    fun `same package is deduplicated while its request is pending`() {
        val gate = LatestPackageRequestGate()

        assertNotNull(gate.acquire("com.spotify.music"))
        assertNull(gate.acquire("com.spotify.music"))
    }

    @Test
    fun `new package invalidates the previous response`() {
        val gate = LatestPackageRequestGate()
        val old = gate.acquire("com.spotify.music")!!
        val current = gate.acquire("deezer.android.app")!!

        assertFalse(gate.isCurrent(old))
        assertTrue(gate.isCurrent(current))
    }

    @Test
    fun `finishing an old request cannot release the current request`() {
        val gate = LatestPackageRequestGate()
        val old = gate.acquire("com.spotify.music")!!
        val current = gate.acquire("deezer.android.app")!!

        gate.release(old)

        assertTrue(gate.isCurrent(current))
        assertNull(gate.acquire("deezer.android.app"))
    }

    @Test
    fun `clear invalidates a pending response`() {
        val gate = LatestPackageRequestGate()
        val pending = gate.acquire("com.spotify.music")!!

        gate.clear()

        assertFalse(gate.isCurrent(pending))
        assertNotNull(gate.acquire("com.spotify.music"))
    }
}
