package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePostFrameStartupGateTest {

    @Test
    fun runsOnlyAfterFirstFrameWhileActivityIsStarted() {
        assertFalse(HomePostFrameStartupGate.canRun(false, true, false, false, false))
        assertFalse(HomePostFrameStartupGate.canRun(true, false, false, false, false))
        assertTrue(HomePostFrameStartupGate.canRun(true, true, false, false, false))
    }

    @Test
    fun rejectsRepeatedOrUnavailableActivity() {
        assertFalse(HomePostFrameStartupGate.canRun(true, true, true, false, false))
        assertFalse(HomePostFrameStartupGate.canRun(true, true, false, true, false))
        assertFalse(HomePostFrameStartupGate.canRun(true, true, false, false, true))
    }
}
