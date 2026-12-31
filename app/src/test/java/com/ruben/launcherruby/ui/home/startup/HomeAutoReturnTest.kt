package com.ruben.launcherruby.ui.home.startup

import android.app.Application
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.os.ResultReceiver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayService
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowSystemClock
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeAutoReturnTest {
    @Test fun modalFocusLossDuringPlaybackConfirmationRestartsTheStartupDelay() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.io } returns dispatcher
        try {
            Fixture { true }.use { fixture ->
                fixture.resumeInBackground = true
                fixture.scheduleStartupReturn()
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                assertEquals(1, fixture.backgroundResumeAttempts)
                assertEquals(0, fixture.playerLaunches)

                fixture.setStartupFocus(false)
                fixture.setStartupFocus(true)
                testScheduler.advanceTimeBy(3_000L)
                testScheduler.runCurrent()
                assertEquals(0, fixture.playerLaunches)

                fixture.setStartupFocus(false)
                fixture.setStartupFocus(true)
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                assertEquals(2, fixture.backgroundResumeAttempts)
                assertEquals(0, fixture.playerLaunches)

                testScheduler.advanceTimeBy(3_000L)
                testScheduler.runCurrent()
                assertEquals(1, fixture.playerLaunches)
            }
        } finally {
            unmockkObject(DispatcherProvider)
            Dispatchers.resetMain()
        }
    }

    @Test fun timerOnlyReturnsWhenTheOriginalAppIsConfirmed() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            ShadowSettings.setCanDrawOverlays(false)
            for (foreground in listOf(null, false, true)) {
                Fixture { foreground }.use { fixture ->
                    fixture.schedule()
                    fixture.awaitReturn()
                    assertEquals(if (foreground == true) 1 else 0, fixture.homeLaunches)
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun overlayCountdownRequiresConfirmationButAnExplicitTapReturnsWithoutUsageAccess() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        ShadowSettings.setCanDrawOverlays(true)
        try {
            Fixture { null }.use { fixture ->
                fixture.schedule()
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                fixture.awaitReturn()
                assertEquals(0, fixture.homeLaunches)

                fixture.schedule()
                fixture.send(AutoResumeOverlayReturnController.Event.MANUAL)
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                fixture.awaitReturn()
                assertEquals(1, fixture.homeLaunches)
            }
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun losingTheStartupOverlayPreservesTheOriginalReturnDeadline() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.io } returns dispatcher
        every { DispatcherProvider.telemetry } returns dispatcher
        ShadowSettings.setCanDrawOverlays(true)
        try {
            Fixture { true }.use { fixture ->
                fixture.scheduleStartupReturn()
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                val returnStarted = testScheduler.currentTime

                testScheduler.advanceTimeBy(59_000L)
                ShadowSystemClock.advanceBy(59L, TimeUnit.SECONDS)
                fixture.send(AutoResumeOverlayReturnController.Event.UNAVAILABLE)
                fixture.awaitReturn()

                assertEquals(1, fixture.homeLaunches)
                assertEquals(returnStarted + 60_000L, testScheduler.currentTime)
            }
        } finally {
            unmockkObject(DispatcherProvider)
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun duplicateScheduleReturnAfterAutoResumePreservesActiveStartupCountdownAndInFlightReturn() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.io } returns dispatcher
        every { DispatcherProvider.telemetry } returns dispatcher
        ShadowSettings.setCanDrawOverlays(true)
        val telemetryGate = CompletableDeferred<Boolean?>()
        try {
            Fixture { telemetryGate.getCompleted() }.use { fixture ->
                fixture.scheduleStartupReturn()
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                assertEquals(1, fixture.overlayStarts)

                // A duplicate callback while startup countdown is active must not restart the overlay.
                fixture.scheduleReturnOnly("test.player")
                assertEquals(1, fixture.overlayStarts)
                assertEquals(0, fixture.overlayStops)

                // An in-flight returnToHome must not be aborted by a late scheduleReturnAfterAutoResume.
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                val inFlightJob = fixture.currentReturnJob()
                assertTrue(requireNotNull(inFlightJob).isActive)
                fixture.scheduleReturnOnly("test.player")
                assertSame(inFlightJob, fixture.currentReturnJob())
                assertTrue(inFlightJob.isActive)

                telemetryGate.complete(true)
                fixture.awaitReturn()
                assertEquals(1, fixture.homeLaunches)
            }
        } finally {
            unmockkObject(DispatcherProvider)
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun duplicateReadinessDoesNotRestartManualAppTimerOrOverlay() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            Fixture { true }.use { fixture ->
                ShadowSettings.setCanDrawOverlays(false)
                fixture.schedule()
                val original = requireNotNull(fixture.currentReturnJob())
                fixture.scheduleReturnOnly("test.player")
                assertSame(original, fixture.currentReturnJob())

                ShadowSettings.setCanDrawOverlays(true)
                fixture.schedule()
                fixture.scheduleReturnOnly("test.player")
                assertEquals(1, fixture.overlayStarts)
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                fixture.scheduleReturnOnly("test.player")
                fixture.awaitReturn()
                assertEquals(1, fixture.homeLaunches)
            }
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun overlayEndingInSettingsRetiresTheTargetEvenAfterSettingsCloses() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        ShadowSettings.setCanDrawOverlays(true)
        try {
            for (event in listOf(AutoResumeOverlayReturnController.Event.RETURN, AutoResumeOverlayReturnController.Event.UNAVAILABLE)) {
                Fixture { true }.use { fixture ->
                    fixture.schedule()
                    fixture.inSettings = true
                    fixture.send(event)
                    fixture.inSettings = false
                    fixture.scheduleReturnOnly("test.player")
                    assertEquals(1, fixture.overlayStarts)
                    assertNull(fixture.currentReturnJob())
                }
            }
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun invalidatedStartupTimerCannotBeRearmedByLateReadiness() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.io } returns dispatcher
        ShadowSettings.setCanDrawOverlays(false)
        try {
            Fixture { true }.use { fixture ->
                fixture.scheduleStartupReturn()
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                fixture.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "never")
                fixture.awaitReturn()
                assertEquals(0, fixture.homeLaunches)
                ShadowSettings.setCanDrawOverlays(true)
                fixture.scheduleReturnOnly("test.player")
                assertEquals(0, fixture.overlayStarts)
            }
        } finally {
            unmockkObject(DispatcherProvider)
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun manualReturnStillNavigatesHomeAfterStartupPolicyInvalidates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.io } returns dispatcher
        ShadowSettings.setCanDrawOverlays(true)
        try {
            Fixture { true }.use { fixture ->
                fixture.scheduleStartupReturn()
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                fixture.prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "never")
                fixture.send(AutoResumeOverlayReturnController.Event.MANUAL)
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                testScheduler.runCurrent()
                assertEquals(1, fixture.homeLaunches)
            }
        } finally {
            unmockkObject(DispatcherProvider)
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun overlayResultReceiverUsesWeakReferenceAndClearsListenerOnDestroy() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        ShadowSettings.setCanDrawOverlays(true)
        try {
            Fixture { true }.use { fixture ->
                fixture.schedule()
                val receiver = fixture.currentOverlayReceiver()
                assertFalse(
                    receiver.javaClass.declaredFields.any {
                        it.type == HomeAutoLaunchController::class.java
                    }
                )
                fixture.destroyController()
                assertNull(fixture.activeOverlayListener())
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                assertEquals(0, fixture.homeLaunches)
            }
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    @Test fun lateScheduleReturnAfterCompletedOrCancelledStartupPlanDoesNotReplay() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider)
        every { DispatcherProvider.io } returns dispatcher
        every { DispatcherProvider.telemetry } returns dispatcher
        ShadowSettings.setCanDrawOverlays(true)
        try {
            // Case 1: Startup overlay finishes with RETURN and skips (unknown foreground).
            Fixture { null }.use { fixture ->
                fixture.scheduleStartupReturn()
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                assertEquals(1, fixture.overlayStarts)

                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                fixture.awaitReturn()
                assertNull(fixture.activeOverlayListener())
                assertEquals(0, fixture.homeLaunches)

                fixture.scheduleReturnOnly("test.player")
                assertEquals(1, fixture.overlayStarts)
                val returnJob = fixture.currentReturnJob()
                assertTrue(returnJob == null || !returnJob.isActive)
            }

            // Case 2: Startup overlay is cancelled via Home button.
            Fixture { true }.use { fixture ->
                fixture.scheduleStartupReturn()
                testScheduler.advanceTimeBy(4_500L)
                testScheduler.runCurrent()
                assertEquals(1, fixture.overlayStarts)

                fixture.send(AutoResumeOverlayReturnController.Event.CANCELLED)
                assertNull(fixture.activeOverlayListener())

                fixture.scheduleReturnOnly("test.player")
                assertEquals(1, fixture.overlayStarts)
                assertNull(fixture.currentReturnJob())
            }

            // Case 3: Manual app open (plan == null) that skips return does not replay on late callback,
            // AND cancelling a superseded in-flight returnToHome does not clear the replacement return target.
            Fixture { null }.use { fixture ->
                fixture.schedule()
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                fixture.awaitReturn()
                assertEquals(0, fixture.homeLaunches)

                fixture.scheduleReturnOnly("test.player")
                assertEquals(1, fixture.overlayStarts)
            }

            Fixture { true }.use { fixture ->
                fixture.schedule()
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                val cancelledJob = requireNotNull(fixture.currentReturnJob())
                assertTrue(cancelledJob.isActive)

                // Supersede with a fresh manual target before the suspended returnJob completes.
                fixture.schedule()
                assertTrue(cancelledJob.isCancelled)
                fixture.send(AutoResumeOverlayReturnController.Event.RETURN)
                fixture.awaitReturn()
                assertEquals(1, fixture.homeLaunches)
            }
        } finally {
            unmockkObject(DispatcherProvider)
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    private class Fixture(foreground: () -> Boolean?) : AutoCloseable {
        private var overlay: ResultReceiver? = null
        private var homeForeground = false
        private var startupFocus = true
        var inSettings = false
        var resumeInBackground = false
        var backgroundResumeAttempts = 0
            private set
        var playerLaunches = 0
            private set
        private val player = ComponentName("test.player", "test.player.MainActivity")
        private val launchablePackages by lazy {
            mockk<PackageManager> {
                every { getLaunchIntentForPackage(player.packageName) } answers { Intent().setComponent(player) }
            }
        }
        var homeLaunches = 0
            private set
        var overlayStarts = 0
            private set
        var overlayStops = 0
            private set

        private val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
        }
        private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getPackageManager(): PackageManager = launchablePackages

            override fun startActivity(intent: Intent) {
                if (intent.component == player) {
                    playerLaunches++
                    homeForeground = false
                    return
                }
                assertEquals(HomeActivity::class.java.name, intent.component?.className)
                homeLaunches++
            }

            @Suppress("DEPRECATION")
            override fun startService(service: Intent): ComponentName? {
                overlayStarts++
                overlay = service.getParcelableExtra(AutoResumeOverlayService.EXTRA_CALLBACK)
                return service.component
            }

            override fun stopService(name: Intent): Boolean {
                overlayStops++
                return true
            }
        }
        val prefs = ProfilePrefsManager(context)
        private val executedProfiles = HomeAutoLaunchController::class.java
            .getDeclaredField("autoLaunchExecutedProfiles")
            .apply { isAccessible = true }
            .get(null) as MutableSet<*>

        init {
            executedProfiles.clear()
        }

        private val controller = HomeAutoLaunchController(context, prefs, owner.lifecycleScope,
            isActivityUnavailable = { false }, isPackagePlaybackActive = { false },
            tryResumeInBackground = { backgroundResumeAttempts++; resumeInBackground },
            isUserBusyInSettings = { inSettings },
            isLauncherForeground = { homeForeground }, stayedInApp = { _, _ -> foreground() },
            isStartupUiReady = { startupFocus },
            powerState = MutableStateFlow(McuState()))

        fun setStartupFocus(hasFocus: Boolean) {
            startupFocus = hasFocus
            controller.onStartupFocusChanged(hasFocus)
        }

        fun scheduleStartupReturn() {
            prefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, true)
            prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, player.packageName)
            prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_2, "")
            prefs.putString(Prefs.Key.AUTO_LAUNCH_RETURN, "1m")
            homeForeground = true
            controller.schedulePostStartup()
        }

        fun schedule() {
            controller.onMusicAppOpening("test.player")
            controller.scheduleReturnAfterAutoResume("test.player")
        }

        fun scheduleReturnOnly(packageName: String) {
            controller.scheduleReturnAfterAutoResume(packageName)
        }

        fun currentReturnJob(): Job? =
            controller.javaClass.getDeclaredField("returnJob").apply { isAccessible = true }.get(controller) as Job?

        fun currentOverlayReceiver(): ResultReceiver = requireNotNull(overlay)

        fun activeOverlayListener(): Any? =
            controller.javaClass.getDeclaredField("activeOverlayListener").apply { isAccessible = true }.get(controller)

        fun destroyController() {
            controller.destroy()
        }

        fun send(event: AutoResumeOverlayReturnController.Event) {
            requireNotNull(overlay).send(event.code, null)
            shadowOf(Looper.getMainLooper()).idle()
        }

        suspend fun awaitReturn() {
            val job = controller.javaClass.getDeclaredField("returnJob").apply { isAccessible = true }
                .get(controller) as Job
            job.join()
        }

        override fun close() {
            controller.destroy()
            executedProfiles.clear()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }
}
