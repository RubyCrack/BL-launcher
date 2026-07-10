package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardTachoUpdateGateTest {

    @Test
    fun updatesWhenNoPreviousRenderExists() {
        assertTrue(HomeCardTachoUpdateGate.shouldUpdate(25L, 0L, 25L))
    }

    @Test
    fun skipsBeforeTheRefreshInterval() {
        assertFalse(HomeCardTachoUpdateGate.shouldUpdate(49L, 25L, 25L))
    }

    @Test
    fun updatesAtTheRefreshInterval() {
        assertTrue(HomeCardTachoUpdateGate.shouldUpdate(50L, 25L, 25L))
    }
}
