package com.ruben.launcherruby.ui.main.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class MainProfileLaunchRecoveryPolicyTest {

    @Test
    fun availablePackageLaunchesExternally() {
        assertEquals(
            MainProfileLaunchRecoveryAction.LAUNCH_EXTERNAL,
            MainProfileLaunchRecoveryPolicy.resolve(launchIntentAvailable = true)
        )
    }

    @Test
    fun missingPackageFallsBackToInternalHome() {
        assertEquals(
            MainProfileLaunchRecoveryAction.FALLBACK_INTERNAL_HOME,
            MainProfileLaunchRecoveryPolicy.resolve(launchIntentAvailable = false)
        )
    }
}
