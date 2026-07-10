package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardTachoUpdateGateTest {

    @Test
    fun updatesWhenNoPreviousRenderExists() {
        assertTrue(HomeCardTachoUpdateGate.shouldUpdate(40L, 0L, 40L))
    }

    @Test
    fun skipsBeforeTheRefreshInterval() {
        assertFalse(HomeCardTachoUpdateGate.shouldUpdate(79L, 40L, 40L))
    }

    @Test
    fun updatesAtTheRefreshInterval() {
        assertTrue(HomeCardTachoUpdateGate.shouldUpdate(80L, 40L, 40L))
    }
}
