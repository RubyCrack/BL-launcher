package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardMapInflationGateTest {

    @Test
    fun inflatesWhenContentHasNotBeenInflatedYet() {
        assertTrue(HomeCardMapInflationGate.shouldInflate(alreadyInflated = false))
    }

    @Test
    fun rejectsRepeatedInflation() {
        assertFalse(HomeCardMapInflationGate.shouldInflate(alreadyInflated = true))
    }
}
