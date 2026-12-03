package com.ruben.launcherruby.ui.home.dashboard

import android.view.View
import android.view.Window
import androidx.lifecycle.Lifecycle
import com.ruben.launcherruby.features.maps.FreeformMapWindowLauncher
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HomeFreeformRestorePreDrawTest {
    @Test
    fun launchFailureShowsPromptAndSuccessfulRetryClearsIt() {
        mockkObject(FreeformMapWindowLauncher, JancarMcuEventMonitor)
        try {
            val map = View(RuntimeEnvironment.getApplication())
            val decor = View(RuntimeEnvironment.getApplication())
            val home = mockk<HomeActivity>(relaxed = true) {
                every { window } returns mockk<Window> { every { decorView } returns decor }
            }
            val card = mockk<HomeCardDashboardController>(relaxUnitFun = true) {
                every { mapContainerView } returns map
            }
            every { JancarMcuEventMonitor.state } returns MutableStateFlow(McuState())
            every { FreeformMapWindowLauncher.launchInViewBounds(home, map, any()) } returnsMany listOf(
                FreeformMapWindowLauncher.LaunchResult.FAILED,
                FreeformMapWindowLauncher.LaunchResult.LAUNCHED
            )
            val controller = HomeFreeformController()

            assertFalse(controller.launch(home, card, true, true, null))
            verify(exactly = 1) { card.showFreeformLaunchFailure() }
            verify(exactly = 0) { card.clearFreeformLaunchFailure() }
            assertTrue(controller.launch(home, card, true, true, null))
            verify(exactly = 1) { card.clearFreeformLaunchFailure() }
            controller.clearTapExclusion()
        } finally {
            unmockkObject(FreeformMapWindowLauncher, JancarMcuEventMonitor)
        }
    }

    @Test
    fun preDrawHonorsTheCurrentAttemptGate() {
        mockkObject(FreeformMapWindowLauncher, JancarMcuEventMonitor)
        try {
            val map = View(RuntimeEnvironment.getApplication())
            val decor = View(RuntimeEnvironment.getApplication())
            val hostWindow = mockk<Window> { every { decorView } returns decor }
            val hostLifecycle = mockk<Lifecycle> { every { currentState } returns Lifecycle.State.RESUMED }
            val home = mockk<HomeActivity>(relaxed = true) {
                every { views } returns HomeViews()
                every { lifecycle } returns hostLifecycle
                every { window } returns hostWindow
                every { hasWindowFocus() } returns true
            }
            val card = mockk<HomeCardDashboardController>(relaxUnitFun = true) {
                every { dashboardType } returns "card"
                every { mapContainerView } returns map
            }
            every { JancarMcuEventMonitor.state } returns MutableStateFlow(McuState())
            every { FreeformMapWindowLauncher.launchInViewBounds(any(), any(), any()) } returns
                FreeformMapWindowLauncher.LaunchResult.LAUNCHED
            val coordinator = HomeDashboardCoordinator().apply {
                attach(home)
                cardMapEnabledActual = false
                cardFreeformEnabledActual = true
                freeformSupportedActual = true
            }
            HomeDashboardCoordinator::class.java.getDeclaredField("activeDashboard").apply {
                isAccessible = true
                set(coordinator, card)
            }
            val results = mutableListOf<Boolean>()
            var allowed = true

            coordinator.restoreCardFreeformMap(canAttempt = { allowed }, onAttempt = { results.add(it) })
            coordinator.restoreCardFreeformMap(onAttempt = { fail("Pending automatic restore was replaced") })
            allowed = false
            map.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(listOf(false), results)
            verify(exactly = 0) { FreeformMapWindowLauncher.launchInViewBounds(any(), any(), any()) }

            coordinator.restoreCardFreeformMap(canAttempt = { allowed }, onAttempt = { results.add(it) })
            allowed = true
            map.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(listOf(false, true), results)
            verify(exactly = 1) { FreeformMapWindowLauncher.launchInViewBounds(home, map, any()) }
        } finally {
            unmockkObject(FreeformMapWindowLauncher, JancarMcuEventMonitor)
        }
    }

    @Test
    fun dismissBeforeRecreateCancelsRestoreAndBringsHostToFrontWhenFreeformActive() {
        mockkObject(FreeformMapWindowLauncher, JancarMcuEventMonitor)
        try {
            val map = View(RuntimeEnvironment.getApplication())
            val decor = mockk<View>(relaxed = true) {
                every { post(any()) } answers { firstArg<Runnable>().run(); true }
            }
            val hostWindow = mockk<Window> { every { decorView } returns decor }
            val hostLifecycle = mockk<Lifecycle> { every { currentState } returns Lifecycle.State.RESUMED }
            val home = mockk<HomeActivity>(relaxed = true) {
                every { views } returns HomeViews()
                every { lifecycle } returns hostLifecycle
                every { window } returns hostWindow
                every { hasWindowFocus() } returns true
                every { isFinishing } returns false
                every { isDestroyed } returns false
            }
            val card = mockk<HomeCardDashboardController>(relaxUnitFun = true) {
                every { mapContainerView } returns map
            }
            every { JancarMcuEventMonitor.state } returns MutableStateFlow(McuState())
            every { FreeformMapWindowLauncher.bringHostToFront(any()) } returns true
            val controller = HomeFreeformController()

            controller.dismissBeforeRecreate(home, isFreeformActive = false)
            verify(exactly = 0) { FreeformMapWindowLauncher.bringHostToFront(any()) }

            controller.markNeedsRestore()
            controller.restoreOnPreDraw(home, card, { true }, { true }, { "com.waze" })
            controller.dismissBeforeRecreate(home, isFreeformActive = true)
            map.viewTreeObserver.dispatchOnPreDraw()

            verify(exactly = 1) { FreeformMapWindowLauncher.bringHostToFront(home) }
            verify(exactly = 0) { FreeformMapWindowLauncher.launchInViewBounds(any(), any(), any()) }

            controller.consumePendingDismissAfterRecreate(home, isFreeformActive = false)
            verify(exactly = 2) { FreeformMapWindowLauncher.bringHostToFront(home) }

            controller.dismissInPlace(home, hadFreeform = true)
            verify(exactly = 3) { FreeformMapWindowLauncher.bringHostToFront(home) }
        } finally {
            unmockkObject(FreeformMapWindowLauncher, JancarMcuEventMonitor)
        }
    }
}
