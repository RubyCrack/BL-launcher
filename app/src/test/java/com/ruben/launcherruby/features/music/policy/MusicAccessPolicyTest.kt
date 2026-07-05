package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAccessPolicyTest {

    @Test fun missingPermissionWithoutActiveMedia_showsGuidance() {
        assertTrue(MusicAccessPolicy.shouldShowGuidance(false, false))
        assertFalse(MusicAccessPolicy.shouldShowGuidance(false, true))
        assertFalse(MusicAccessPolicy.shouldShowGuidance(true, false))
    }
}
