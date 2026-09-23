package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeAutoLaunchSafetyContractTest {
    private val home = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
    private val autoLaunch = File("src/main/java/com/ruben/launcherruby/ui/home/startup/HomeAutoLaunchController.kt").readText()

    @Test
    fun delayedSecondAppDoesNotTakeFocusFromSettings() {
        val execute = autoLaunch.substringAfter("private fun executeAutoLaunch(")
            .substringBefore("private fun launchPackage(")
        val settingsCheck = execute.indexOf("isUserBusyInSettings()")
        val secondLaunch = execute.indexOf("launchPackage(secondPackage, returnMode")
        assertTrue("The delayed launch must check Settings first", settingsCheck >= 0)
        assertTrue(settingsCheck < secondLaunch)
    }

    @Test
    fun returningHomeCancelsThePendingSecondApp() {
        val resume = home.substringAfter("override fun onResume() {")
            .substringBefore("private fun applyShellPresentation()")
        val cancel = resume.indexOf("cancelPendingSecondLaunch()")
        assertTrue("A return to Home must cancel the delayed launch", cancel >= 0)
        assertTrue(cancel < resume.indexOf("resumeCoordinator.resume()"))
        val cancelBackgroundCheck = resume.indexOf("cancelPendingBackgroundResumeChecks()")
        assertTrue("A return to Home must cancel pending music confirmation", cancelBackgroundCheck >= 0)
        assertTrue(cancelBackgroundCheck < resume.indexOf("resumeCoordinator.resume()"))
    }

    @Test
    fun selectorRedirectPreservesTheBootGuardAndSkipsUiTeardown() {
        val destroy = home.substringAfter("override fun onDestroy() {")
            .substringBefore("override fun onLowMemory()")
        val earlyExit = destroy.indexOf("if (!::ui.isInitialized)")
        assertTrue("Home without a binding must exit before creating controllers", earlyExit >= 0)
        assertTrue(earlyExit < destroy.indexOf("phoneCardController.onDestroy()"))
        assertFalse("A selector redirect must not reset once-per-boot auto-launch", destroy.contains("clearProfile("))
    }
}
