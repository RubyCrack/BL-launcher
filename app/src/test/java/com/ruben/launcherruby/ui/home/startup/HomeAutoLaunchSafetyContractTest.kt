package com.ruben.launcherruby.ui.home.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeAutoLaunchSafetyContractTest {
    private val home = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()

    private val dashboard = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt").readText()

    @Test
    fun returningHomeInvalidatesSequenceAndMusicReturnBeforeRestoringStartup() {
        val resume = dashboard.substringAfter("fun onResume() {")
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
        val destroy = dashboard.substringAfter("fun prepareDestroy() {")
            .substringBefore("fun onLowMemory()")
        val earlyExit = destroy.indexOf("if (ui == null)")
        assertTrue("Home without a binding must exit before creating controllers", earlyExit >= 0)
        assertTrue(earlyExit < destroy.indexOf("phoneCardController.onDestroy()"))
        assertTrue(destroy.contains("if (activity == null || destructionPrepared) return"))
        assertTrue(home.contains("if (!dashboardCoordinator.isAttached) PerfProbe.cancelStartupMapTrace()"))
        assertTrue(home.indexOf("if (routeSystemEntry(initialCreate = true)) return") < home.indexOf("dashboardCoordinator.attach(this)"))
        assertFalse("A selector redirect must not reset once-per-boot auto-launch", destroy.contains("clearProfile("))
    }
}
