package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeAutoLaunchSafetyContractTest {
    private val home = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()

    @Test
    fun returningHomeInvalidatesSequenceAndMusicReturnBeforeRestoringStartup() {
        val resume = home.substringAfter("override fun onResume() {")
            .substringBefore("private fun applyShellPresentation()")
        val cancel = resume.indexOf("autoLaunchController.onHomeResumed()")
        assertTrue(cancel >= 0)
        assertTrue(cancel < resume.indexOf("resumeCoordinator.resume()"))
        val cancelMusic = resume.indexOf("musicManager.cancelAutoResumeReturn()")
        assertTrue(cancelMusic >= 0)
        assertTrue(cancelMusic < resume.indexOf("resumeCoordinator.resume()"))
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
