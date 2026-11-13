package com.ruben.launcherruby.ui.home.startup

import android.app.Application
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.core.prefs.Prefs
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeStartupOwnershipTest {
    @Test fun retiringTheDashboardDoesNotSkipHomesOwnPreparation() {
        val home = Robolectric.buildActivity(HomeActivity::class.java).get()
        val stages = mockk<HomeStagedStartupController>(relaxed = true)
        HomeStartupTasks::class.java.getDeclaredField("stagesRef").apply { isAccessible = true }
            .set(home.startupTasks, stages)
        val prepare = HomeActivity::class.java.getDeclaredMethod("prepareHomeDestroy")
            .apply { isAccessible = true }

        prepare.invoke(home)
        verify(exactly = 0) { stages.onDestroyed() }

        home.dashboardCoordinator.attach(home)
        home.dashboardCoordinator.prepareDestroy()
        prepare.invoke(home)
        prepare.invoke(home)
        verify(exactly = 1) { stages.onDestroyed() }
    }

    @Test fun startupAndEachResumeGetTheirOwnPreferenceSnapshot() {
        val home = mockk<HomeActivity>(relaxed = true)
        val prefs = mockk<HomePrefsCache>(relaxed = true)
        every { home.prefsCache } returns prefs
        every { home.dashboardCoordinator.isAttached } returns true
        every { home.dashboardCoordinator.dashboardActual } returns "classic"
        every { home.profilePrefs.getString(Prefs.Key.DASHBOARD_TIPO, any()) } returns "classic"
        val tasks = HomeStartupTasks(home)

        tasks.refreshPreferenceSnapshot()
        tasks.beginResumePreferences()
        assertEquals(HomeResumeResult.RESUMED, tasks.resume.resume())
        tasks.refreshPreferenceSnapshot()
        tasks.refreshPreferenceSnapshot()
        tasks.endResumePreferences()
        verify(exactly = 2) { prefs.refresh() }

        tasks.resume.markProfileRefreshPending()
        tasks.beginResumePreferences()
        assertEquals(HomeResumeResult.RESUMED, tasks.resume.resume())
        tasks.refreshPreferenceSnapshot()
        tasks.endResumePreferences()
        verify(exactly = 3) { prefs.refresh() }

        val stages = mockk<HomeStagedStartupController>(relaxed = true)
        every { stages.isSettled } returns true
        HomeStartupTasks::class.java.getDeclaredField("stagesRef").apply { isAccessible = true }
            .set(tasks, stages)
        tasks.beginResumePreferences()
        assertEquals(HomeResumeResult.RESUMED, tasks.resume.resume())
        tasks.refreshPreferenceSnapshot()
        tasks.endResumePreferences()
        verify(exactly = 4) { prefs.refresh() }
        verifyOrder {
            prefs.refresh()
            home.dashboardCoordinator.applyFunctionalHomeState()
        }

        tasks.refreshPreferenceSnapshot()
        verify(exactly = 5) { prefs.refresh() }
    }
}
