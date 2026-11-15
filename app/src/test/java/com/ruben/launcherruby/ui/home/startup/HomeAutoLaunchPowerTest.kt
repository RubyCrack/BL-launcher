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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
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
class HomeAutoLaunchPowerTest {
    @Test fun sleepRetiresCountdownSequenceReturnAndOverlay() = runTest {
        for (countdown in listOf(true, false)) Fixture(countdown, testScheduler).use { f ->
            f.overlay.start()
            f.publish(McuState(accActive = false, powerAwake = false, powerRevision = 1))
            assertTrue(f.launch.isCancelled)
            assertTrue(f.returnJob.isCancelled)
            assertNull(f.field("launchJob"))
            assertNull(f.field("selectionTarget"))
            assertFalse(f.overlay.isActive)
            assertEquals(1, f.overlayStops)
            assertEquals(0, f.startupReadyReads)
        }
    }

    @Test fun conflatedOffOnRetiresTheOldSessionAndRetriesThroughStartupReadiness() = runTest {
        Fixture(false, testScheduler).use { f ->
            f.publish(McuState(powerRevision = 1))
            assertTrue(f.launch.isCancelled)
            assertTrue(f.returnJob.isCancelled)
            assertNull(f.field("selectionTarget"))
            assertEquals(1, f.startupReadyReads)
        }
    }

    @Test fun liveSleepAndUnobservedNewRevisionRejectDelayedActions() = runTest {
        Fixture(false, testScheduler).use { f ->
            assertTrue(f.hostAvailable())
            f.power.value = McuState(accActive = false, powerAwake = false, powerRevision = 1)
            assertFalse(f.hostAvailable())
            f.power.value = McuState(powerRevision = 1)
            assertFalse(f.hostAvailable())
            f.scheduler.runCurrent()
            assertTrue(f.hostAvailable())
        }
    }

    @Test fun normalAwakeUpdatesKeepAPausedHomesSequenceAndInitialCollectionDoesNotAutostart() = runTest {
        Fixture(false, testScheduler).use { f ->
            f.publish(McuState())
            f.publish(McuState(reverseActive = true))
            assertTrue(f.launch.isActive)
            assertTrue(f.returnJob.isActive)
            assertNotNull(f.field("selectionTarget"))
            assertTrue(f.hostAvailable())
            assertEquals(0, f.startupReadyReads)
        }
    }

    @Test fun actualWakeRetriesThroughTheExistingStartupReadinessGate() = runTest {
        Fixture(false, testScheduler).use { f ->
            f.publish(McuState(accActive = false, powerAwake = false, powerRevision = 1))
            f.publish(McuState(powerRevision = 1))
            assertEquals(1, f.startupReadyReads)
        }
    }

    private class Fixture(countdown: Boolean, val scheduler: TestCoroutineScheduler) : AutoCloseable {
        val power = MutableStateFlow(McuState())
        val launch = Job()
        val returnJob = Job()
        var overlayStops = 0
        var startupReadyReads = 0
        val overlay = AutoResumeOverlayReturnController(
            showOverlay = { true }, stopOverlay = { overlayStops++ },
            canReturnHome = { true }, returnHome = {}, fallback = {}
        )
        private val activityFixture = run {
            Dispatchers.setMain(StandardTestDispatcher(scheduler))
            Robolectric.buildActivity(AppCompatActivity::class.java).create()
        }
        val controller: HomeAutoLaunchController = HomeAutoLaunchController(
            appContext = activityFixture.get().applicationContext,
            profilePrefs = ProfilePrefsManager(activityFixture.get()),
            lifecycleScope = activityFixture.get().lifecycleScope,
            isActivityUnavailable = { false },
            isPackagePlaybackActive = { false },
            isUserBusyInSettings = { false },
            isStartupUiReady = { startupReadyReads++; false },
            powerState = power
        )
        init {
            for ((name, value) in listOf(
                "launchJob" to launch,
                "launchDelayPending" to countdown,
                "returnJob" to returnJob,
                "selectionTarget" to AutoLaunchTarget("player", 1),
                "overlayReturnController" to overlay
            )) controller.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(controller, value)
            scheduler.runCurrent()
        }
        fun publish(state: McuState) {
            power.value = state
            scheduler.runCurrent()
        }
        fun hostAvailable() = controller.javaClass.getDeclaredMethod("hostAvailable")
            .apply { isAccessible = true }.invoke(controller) as Boolean
        fun field(name: String): Any? = controller.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(controller)
        override fun close() {
            controller.destroy()
            activityFixture.destroy()
            launch.cancel()
            returnJob.cancel()
            Dispatchers.resetMain()
        }
    }
}
