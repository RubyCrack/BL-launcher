package com.ruben.launcherruby.ui.home.startup

import android.app.Application
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class HomeAutoLaunchFocusTest {
    @Test fun modalFocusLossCancelsInitialCountdown() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val (controller, countdown, cleanup) = controller(waiting = true)
        try {
            controller.onStartupFocusChanged(false)
            assertTrue(countdown.isCancelled)
            assertNull(field(controller, "launchJob"))
            assertEquals(false, field(controller, "focusLossCancelsLaunch"))
        } finally {
            cleanup()
            Dispatchers.resetMain()
        }
    }

    @Test fun firstAutomaticAppLosingHomeFocusDoesNotCancelItsSequence() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val (controller, sequence, cleanup) = controller(waiting = false)
        try {
            controller.onStartupFocusChanged(false)
            assertTrue(sequence.isActive)
            assertSame(sequence, field(controller, "launchJob"))
        } finally {
            sequence.cancel()
            cleanup()
            Dispatchers.resetMain()
        }
    }

    private fun controller(waiting: Boolean): Triple<HomeAutoLaunchController, Job, () -> Unit> {
        val activityFixture = Robolectric.buildActivity(AppCompatActivity::class.java).create()
        val activity = activityFixture.get()
        val controller = HomeAutoLaunchController(
            appContext = activity.applicationContext,
            profilePrefs = ProfilePrefsManager(activity),
            lifecycleScope = activity.lifecycleScope,
            isActivityUnavailable = { false },
            isPackagePlaybackActive = { false },
            powerState = MutableStateFlow(McuState())
        )
        val job = Job()
        for ((name, value) in listOf("launchJob" to job, "focusLossCancelsLaunch" to waiting)) {
            controller.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(controller, value)
        }
        return Triple(controller, job) {
            controller.destroy()
            activityFixture.destroy()
        }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
}
