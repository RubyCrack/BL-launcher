package com.ruben.launcherruby.ui.home.startup

import android.app.Application
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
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
import kotlinx.coroutines.withContext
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
            f.overlay.start {}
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

    @Test fun callBlocksLaunchImmediatelyAndRetiresReturnUntilHangup() = runTest {
        Fixture(true, testScheduler).use { f ->
            f.overlay.start {}
            f.bluetooth.value = JancarBluetoothClient.BtSnapshot(callStatus = JancarBluetoothClient.CALL_INCOMING)
            assertFalse(f.hostAvailable())
            testScheduler.runCurrent()
            assertTrue(f.launch.isCancelled)
            assertTrue(f.returnJob.isCancelled)
            assertNull(f.field("selectionTarget"))
            assertEquals(1, f.overlayStops)
            f.bluetooth.value = JancarBluetoothClient.BtSnapshot(callStatus = JancarBluetoothClient.CALL_TALKING)
            testScheduler.runCurrent()
            assertEquals(0, f.startupReadyReads)
            f.bluetooth.value = JancarBluetoothClient.BtSnapshot(callStatus = 0)
            testScheduler.runCurrent()
            assertTrue(f.hostAvailable())
            assertEquals(1, f.startupReadyReads)
            assertNull(f.field("selectionTarget"))
        }
    }

    @Test fun callHangupDoesNotScheduleWhenHomeIsBackgroundOrDestroyed() = runTest {
        Fixture(true, testScheduler, launcherForeground = false).use { f ->
            f.bluetooth.value = JancarBluetoothClient.BtSnapshot(callStatus = JancarBluetoothClient.CALL_INCOMING)
            testScheduler.runCurrent()
            f.bluetooth.value = JancarBluetoothClient.BtSnapshot(callStatus = 0)
            testScheduler.runCurrent()
            assertEquals(0, f.startupReadyReads)
        }
        val f = Fixture(true, testScheduler, launcherForeground = true)
        f.controller.destroy()
        f.bluetooth.value = JancarBluetoothClient.BtSnapshot(callStatus = JancarBluetoothClient.CALL_INCOMING)
        testScheduler.runCurrent()
        f.bluetooth.value = JancarBluetoothClient.BtSnapshot(callStatus = 0)
        testScheduler.runCurrent()
        assertEquals(0, f.startupReadyReads)
        f.close()
    }

    @Test fun conflatedOffOnRetiresTheOldSessionAndRetriesThroughStartupReadiness() = runTest {
        Fixture(false, testScheduler).use { f ->
            val executed = HomeAutoLaunchController::class.java
                .getDeclaredField("autoLaunchExecutedProfiles")
                .apply { isAccessible = true }
                .get(null) as MutableSet<String>
            executed.add("DEFAULT")
            f.publish(McuState(powerRevision = 1))
            assertTrue(executed.isEmpty())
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

    @Test fun controllerCreationOnNewPowerRevisionClearsExecutedProfilesAndHandlesNullBootId() = runTest {
        @Suppress("UNCHECKED_CAST")
        val executed = HomeAutoLaunchController::class.java
            .getDeclaredField("autoLaunchExecutedProfiles")
            .apply { isAccessible = true }
            .get(null) as MutableSet<String>
        val revField = HomeAutoLaunchController::class.java
            .getDeclaredField("autoLaunchPowerRevision")
            .apply { isAccessible = true }
        val prevRev = revField.get(null)
        try {
            executed.add("DEFAULT")
            Fixture(false, testScheduler, initialState = McuState(powerRevision = 42L)).use {
                assertTrue(executed.isEmpty())
            }
            Fixture(false, testScheduler, initialState = McuState(powerRevision = 0L)).use { f ->
                HomeAutoLaunchController::class.java
                    .getDeclaredField("bootIdActual\$delegate")
                    .apply { isAccessible = true }
                    .set(f.controller, lazyOf<String?>(null))
                assertEquals(false, f.call("yaLanzadoEnEsteArranque"))
            }
        } finally {
            executed.clear()
            revField.set(null, prevRev)
        }
    }

    @Test fun persistedBootGuardSurvivesProcessRestartUntilAnObservedWake() = runTest {
        Fixture(false, testScheduler).use { f ->
            HomeAutoLaunchController::class.java
                .getDeclaredField("bootIdActual\$delegate")
                .apply { isAccessible = true }
                .set(f.controller, lazyOf("same-kernel-boot"))
            f.profiles.putString(Prefs.Key.AUTO_LAUNCH_BOOT_ID, "same-kernel-boot")
            assertEquals(true, f.call("yaLanzadoEnEsteArranque"))
            f.publish(McuState(powerAwake = false, powerRevision = 1))
            f.publish(McuState(powerRevision = 1))
            assertEquals(false, f.call("yaLanzadoEnEsteArranque"))
        }
    }

    @Test fun firstSuccessfulWakePersistsTheStableBootId() = runTest {
        Fixture(false, testScheduler, initialState = McuState(powerRevision = 1L)).use { f ->
            HomeAutoLaunchController::class.java
                .getDeclaredField("bootIdActual\$delegate").apply { isAccessible = true }
                .set(f.controller, lazyOf("wake-kernel-boot"))
            f.profiles.putString(Prefs.Key.AUTO_LAUNCH_BOOT_ID, "previous-kernel-boot")
            HomeAutoLaunchController::class.java
                .getDeclaredMethod("marcarLanzadoEnEsteArranque", String::class.java).apply { isAccessible = true }
                .invoke(f.controller, f.profiles.activeProfile)
            withContext(DispatcherProvider.storage) {
                assertEquals("wake-kernel-boot", f.profiles.getNullableString(Prefs.Key.AUTO_LAUNCH_BOOT_ID))
            }
        }
    }

    private class Fixture(
        countdown: Boolean,
        val scheduler: TestCoroutineScheduler,
        initialState: McuState = McuState(),
        launcherForeground: Boolean = true
    ) : AutoCloseable {
        val power = MutableStateFlow(initialState)
        val bluetooth = MutableStateFlow(JancarBluetoothClient.BtSnapshot())
        val launch = Job()
        val returnJob = Job()
        var overlayStops = 0
        var startupReadyReads = 0
        val overlay = AutoResumeOverlayReturnController(
            showOverlay = { true }, stopOverlay = { overlayStops++ },
            canReturnHome = { true }, returnHome = {}
        )
        private val activityFixture = run {
            Dispatchers.setMain(StandardTestDispatcher(scheduler))
            Robolectric.buildActivity(AppCompatActivity::class.java).create()
        }
        val profiles = ProfilePrefsManager(activityFixture.get())
        val controller: HomeAutoLaunchController = HomeAutoLaunchController(
            appContext = activityFixture.get().applicationContext,
            profilePrefs = profiles,
            lifecycleScope = activityFixture.get().lifecycleScope,
            isActivityUnavailable = { false },
            isPackagePlaybackActive = { false },
            isUserBusyInSettings = { false },
            isLauncherForeground = { launcherForeground },
            isStartupUiReady = { startupReadyReads++; false },
            powerState = power,
            bluetoothState = bluetooth
        )
        init {
            for ((name, value) in listOf(
                "launchJob" to launch,
                "focusLossCancelsLaunch" to countdown,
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
        fun hostAvailable() = call("hostAvailable") as Boolean
        fun call(name: String): Any? = controller.javaClass.getDeclaredMethod(name)
            .apply { isAccessible = true }.invoke(controller)
        fun field(name: String): Any? = controller.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(controller)
        override fun close() {
            controller.destroy()
            activityFixture.destroy()
            launch.cancel()
            returnJob.cancel()
            @Suppress("UNCHECKED_CAST")
            val executed = HomeAutoLaunchController::class.java
                .getDeclaredField("autoLaunchExecutedProfiles")
                .apply { isAccessible = true }
                .get(null) as MutableSet<String>
            executed.clear()
            HomeAutoLaunchController::class.java
                .getDeclaredField("autoLaunchPowerRevision")
                .apply { isAccessible = true }
                .set(null, null)
            Dispatchers.resetMain()
        }
    }
}
