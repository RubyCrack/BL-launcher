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
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayService
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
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
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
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
            ShadowSettings.setCanDrawOverlays(false)
            Dispatchers.resetMain()
        }
    }

    private class Fixture(foreground: () -> Boolean?) : AutoCloseable {
        private var overlay: ResultReceiver? = null
        private var homeForeground = false
        private val player = ComponentName("test.player", "test.player.MainActivity")
        private val launchablePackages by lazy {
            mockk<PackageManager> {
                every { getLaunchIntentForPackage(player.packageName) } answers { Intent().setComponent(player) }
            }
        }
        var homeLaunches = 0
            private set

        private val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
        }
        private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getPackageManager(): PackageManager = launchablePackages

            override fun startActivity(intent: Intent) {
                if (intent.component == player) {
                    homeForeground = false
                    return
                }
                assertEquals(HomeActivity::class.java.name, intent.component?.className)
                homeLaunches++
            }

            @Suppress("DEPRECATION")
            override fun startService(service: Intent): ComponentName? {
                overlay = service.getParcelableExtra(AutoResumeOverlayService.EXTRA_CALLBACK)
                return service.component
            }

            override fun stopService(name: Intent) = true
        }
        private val prefs = ProfilePrefsManager(context)
        private val controller = HomeAutoLaunchController(context, prefs, owner.lifecycleScope,
            isActivityUnavailable = { false }, isPackagePlaybackActive = { false },
            isLauncherForeground = { homeForeground }, stayedInApp = { _, _ -> foreground() },
            powerState = MutableStateFlow(McuState()))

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
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }
}
