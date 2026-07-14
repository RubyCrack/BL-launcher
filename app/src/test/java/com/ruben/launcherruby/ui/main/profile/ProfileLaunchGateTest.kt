package com.ruben.launcherruby.ui.main.profile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileLaunchGateTest {
    @Test
    fun activeResumedSelectionCanLaunch() {
        assertTrue(ProfileLaunchGate.canLaunch(true, false, false, true))
    }

    @Test
    fun pausedActivityCannotLaunch() {
        assertFalse(ProfileLaunchGate.canLaunch(false, false, false, true))
    }

    @Test
    fun finishingActivityCannotLaunch() {
        assertFalse(ProfileLaunchGate.canLaunch(true, true, false, true))
    }

    @Test
    fun destroyedActivityCannotLaunch() {
        assertFalse(ProfileLaunchGate.canLaunch(true, false, true, true))
    }

    @Test
    fun cancelledSelectionCannotLaunch() {
        assertFalse(ProfileLaunchGate.canLaunch(true, false, false, false))
    }
}
