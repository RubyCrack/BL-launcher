package com.ruben.launcherruby.ui.common

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppAlertManagerStartupContractTest {
    private val managerSource = File(
        "src/main/java/com/ruben/launcherruby/ui/common/InAppAlertManager.kt"
    ).readText()
    private val startupHealthSource = File(
        "src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupHealthController.kt"
    ).readText()

    @Test
    fun startupWarningsUseTheQueuedHudEntryPoint() {
        assertTrue(startupHealthSource.contains("InAppAlertManager.showStartup("))
        assertFalse(startupHealthSource.contains("AlertUtils.show("))
    }

    @Test
    fun managerDeliversPendingStartupAlertOnResumeAndExpiresIt() {
        assertTrue(managerSource.contains("fun showStartup("))
        assertTrue(managerSource.contains("pendingStartupAlert"))
        assertTrue(managerSource.contains("deliverPendingStartupAlert()"))
        assertTrue(managerSource.contains("expirePendingStartupAlert"))

        val startupApi = managerSource.substringAfter("fun showStartup(")
            .substringBefore("override fun onActivityResumed")
        assertFalse(startupApi.contains("Toast.makeText"))
    }
}
