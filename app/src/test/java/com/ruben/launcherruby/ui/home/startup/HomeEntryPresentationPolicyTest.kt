package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeEntryPresentationPolicyTest {

    @Test
    fun splashIsAppliedOnlyDuringInitialCreation() {
        assertTrue(HomeEntryPresentationPolicy.shouldApplySplash(initialCreate = true))
        assertFalse(HomeEntryPresentationPolicy.shouldApplySplash(initialCreate = false))
    }
}
