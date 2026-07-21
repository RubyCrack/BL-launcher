package com.ruben.launcherruby.core.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeferredStartupGateTest {

    @Test
    fun releasesDeferredWorkOnlyOnce() {
        val gate = DeferredStartupGate()

        assertTrue(gate.tryRelease())
        assertFalse(gate.tryRelease())
    }
}
