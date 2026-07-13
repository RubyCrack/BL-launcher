package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoLaunchTimingPolicyTest {

    @Test fun slowHeadUnitTimingLeavesStartupRoom() {
        assertEquals(12_000L, AutoLaunchTimingPolicy.BETWEEN_APPS_DELAY_MS)
    }
}
