package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeInitialResumePolicyTest {
    @Test fun `cold resume defers work until staged startup settles`() {
        assertFalse(HomeInitialResumePolicy.shouldApplyImmediately(startupSettled = false))
    }

    @Test fun `warm resume applies work immediately after startup settles`() {
        assertTrue(HomeInitialResumePolicy.shouldApplyImmediately(startupSettled = true))
    }
}
