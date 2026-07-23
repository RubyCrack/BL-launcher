package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeSecondaryStartupGateTest {
    @Test fun `map signal waits for essentials`() {
        val gate = HomeSecondaryStartupGate()
        assertNull(gate.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED))
        assertEquals(
            HomeSecondaryReleaseReason.MAP_CONFIGURED,
            gate.onEssentialsReady()
        )
    }

    @Test fun `essentials wait for map signal`() {
        val gate = HomeSecondaryStartupGate()
        assertNull(gate.onEssentialsReady())
        assertEquals(
            HomeSecondaryReleaseReason.TIMEOUT,
            gate.onMapSignal(HomeSecondaryReleaseReason.TIMEOUT)
        )
    }

    @Test fun `first map signal wins and release happens once`() {
        val gate = HomeSecondaryStartupGate()
        gate.onMapSignal(HomeSecondaryReleaseReason.MAP_FAILED)
        gate.onMapSignal(HomeSecondaryReleaseReason.TIMEOUT)
        assertEquals(HomeSecondaryReleaseReason.MAP_FAILED, gate.onEssentialsReady())
        assertNull(gate.onMapSignal(HomeSecondaryReleaseReason.MAP_CONFIGURED))
        assertNull(gate.onEssentialsReady())
    }
}
