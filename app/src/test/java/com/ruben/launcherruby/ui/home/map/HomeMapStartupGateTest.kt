package com.ruben.launcherruby.ui.home.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapStartupGateTest {

    @Test
    fun waitsForFirstFrameAndStartedLifecycle() {
        assertFalse(HomeMapStartupGate.canInitialize(false, true, false, false, false))
        assertFalse(HomeMapStartupGate.canInitialize(true, false, false, false, false))
        assertTrue(HomeMapStartupGate.canInitialize(true, true, false, false, false))
    }

    @Test
    fun rejectsFinishingDestroyedOrAlreadyInitializedActivity() {
        assertFalse(HomeMapStartupGate.canInitialize(true, true, true, false, false))
        assertFalse(HomeMapStartupGate.canInitialize(true, true, false, true, false))
        assertFalse(HomeMapStartupGate.canInitialize(true, true, false, false, true))
    }
}
