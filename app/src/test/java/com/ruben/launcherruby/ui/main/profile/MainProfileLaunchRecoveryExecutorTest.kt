package com.ruben.launcherruby.ui.main.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class MainProfileLaunchRecoveryExecutorTest {

    @Test
    fun fallbackPersistsInternalPackageWarnsAndLaunchesHomeInOrder() {
        val effects = mutableListOf<String>()
        val executor = MainProfileLaunchRecoveryExecutor(
            persistInternalPackage = { effects += "persist:$it" },
            showMissingPackageWarning = { effects += "warn:$it" },
            launchInternalHome = { effects += "home" }
        )

        executor.recover("profile.package.key", "missing.package")

        assertEquals(
            listOf("persist:profile.package.key", "warn:missing.package", "home"),
            effects
        )
    }
}
