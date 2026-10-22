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
        val resume = home.substringAfter("fun onResume() {")
            .substringBefore("private fun applyShellPresentation()")
        val cancel = resume.indexOf("autoLaunchController.onHomeResumed()")
        assertTrue(cancel >= 0)
        assertTrue(cancel < resume.indexOf("startupTasks.resume.resume()"))
        val cancelMusic = resume.indexOf("musicManager.cancelAutoResumeReturn()")
        assertTrue(cancelMusic >= 0)
        assertTrue(cancelMusic < resume.indexOf("startupTasks.resume.resume()"))
    }

    @Test
    fun selectorRedirectPreservesTheBootGuardAndSkipsUiTeardown() {
        val destroy = home.substringAfter("private fun prepareHomeDestroy() {")
            .substringBefore("private var runtimeDetached")
        val earlyExit = destroy.indexOf("if (!dashboardCoordinator.isAttached || dashboardCoordinator.destructionPrepared) return")
        assertTrue("Home without a binding must exit before creating controllers", earlyExit >= 0)
        assertTrue(earlyExit < destroy.indexOf("dashboardCoordinator.prepareDestroy()"))
        assertTrue(home.contains("{ prepareHomeDestroy() }"))
        assertTrue(dashboard.contains("if (destructionPrepared) return"))
        assertTrue(home.indexOf("if (routeSystemEntry(initialCreate = true)) return") < home.indexOf("attachDashboard()"))
        assertFalse("A selector redirect must not reset once-per-boot auto-launch", destroy.contains("clearProfile("))
    }
}
