package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeStartupPhasePolicyTest {
    @Test
    fun `only terminal map startup states release secondary work`() {
        assertEquals(
            HomeSecondaryReleaseReason.MAP_CONFIGURED,
            HomeStartupPhasePolicy.releaseReason(StartupMapPhase.MAP_READY_CONFIGURED)
        )
        assertEquals(
            HomeSecondaryReleaseReason.MAP_UNAVAILABLE,
            HomeStartupPhasePolicy.releaseReason(StartupMapPhase.UNAVAILABLE)
        )
        assertEquals(
            HomeSecondaryReleaseReason.MAP_FAILED,
            HomeStartupPhasePolicy.releaseReason(StartupMapPhase.FAILED)
        )
        assertNull(HomeStartupPhasePolicy.releaseReason(StartupMapPhase.INFLATE_START))
        assertNull(HomeStartupPhasePolicy.releaseReason(StartupMapPhase.MAP_LOADED))
    }
}
