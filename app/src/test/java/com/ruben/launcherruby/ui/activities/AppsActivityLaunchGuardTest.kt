package com.ruben.launcherruby.ui.activities

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.models.AppInfo
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppsActivityLaunchGuardTest {

    private val target = AppInfo("Target", "com.example.target", "com.example.target.MainActivity")

    @Before
    fun setUp() {
        AppIconCache.trim()
        mockkObject(AppRegistryManager)
        every { AppRegistryManager.getCachedApps() } returns listOf(target)
        coEvery { AppRegistryManager.loadApps(any()) } returns listOf(target)
    }

    @After
    fun tearDown() {
        unmockkStatic(SystemClock::class)
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(false)
        unmockkObject(AppRegistryManager)
        AppIconCache.trim()
    }

    @Test
    fun monotonicGuardDebouncesRapidClicksEvenAtElapsedZeroAndExpiresAfterTimeoutOrResume() {
        installTargetPackage()
        var nowMs = 0L
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } answers { nowMs }

        val controller = Robolectric.buildActivity(AppsActivity::class.java).setup()
        val activity = controller.get()
        try {
            // Even when SystemClock.elapsedRealtime() == 0L, rapid second click is debounced.
            invokeLaunch(activity, target)
            assertNotNull(shadowOf(activity).nextStartedActivity)
            invokeLaunch(activity, target)
            assertNull(shadowOf(activity).nextStartedActivity)

            // Within 2000ms guard -> still blocked.
            nowMs = 500L
            invokeLaunch(activity, target)
            assertNull(shadowOf(activity).nextStartedActivity)

            // Past 2000ms guard -> allowed without needing onResume.
            nowMs = 2_000L
            invokeLaunch(activity, target)
            assertNotNull(shadowOf(activity).nextStartedActivity)

            // Resuming resets the guard immediately.
            controller.pause().resume()
            nowMs = 2_010L
            invokeLaunch(activity, target)
            assertNotNull(shadowOf(activity).nextStartedActivity)

            // Paused activity ignores launch and does not arm the guard.
            controller.pause()
            invokeLaunch(activity, target)
            assertNull(shadowOf(activity).nextStartedActivity)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedLaunchAllowsImmediateRetryAndOnTrimMemoryClearsCacheBeforeAdapterExists() {
        installTargetPackage()
        val loadGate = CompletableDeferred<List<AppInfo>>()
        every { AppRegistryManager.getCachedApps() } returns null
        coEvery { AppRegistryManager.loadApps(any()) } coAnswers { loadGate.await() }

        val controller = Robolectric.buildActivity(AppsActivity::class.java).create().start().resume()
        val activity = controller.get()
        try {
            // appsAdapter is naturally null while loadApps is suspended.
            AppIconCache.loadCached("com.example.icon") { ColorDrawable(Color.GREEN) }
            assertNotNull(AppIconCache["com.example.icon"])

            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            assertNotNull(AppIconCache["com.example.icon"])

            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertNull(AppIconCache["com.example.icon"])

            val missing = AppInfo("Missing", "missing.pkg", "missing.Activity")
            shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
            invokeLaunch(activity, missing)
            assertNull(shadowOf(activity).nextStartedActivity)

            // Failed launch cleared the guard, so immediate retry with a valid app succeeds.
            invokeLaunch(activity, target)
            assertNotNull(shadowOf(activity).nextStartedActivity)
        } finally {
            loadGate.complete(emptyList())
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun longPressAppInfoOpensApplicationDetailsSettings() {
        val controller = Robolectric.buildActivity(AppsActivity::class.java).setup()
        val activity = controller.get()
        try {
            AppsActivity::class.java.getDeclaredMethod("abrirInfoApp", AppInfo::class.java)
                .apply { isAccessible = true }
                .invoke(activity, target)
            val infoIntent = shadowOf(activity).nextStartedActivity
            assertNotNull(infoIntent)
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, infoIntent.action)
            assertEquals("package:${target.packageName}", infoIntent.dataString)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun installTargetPackage() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).installPackage(
            PackageInfo().apply {
                packageName = target.packageName
                applicationInfo = ApplicationInfo().apply { packageName = target.packageName }
                activities = arrayOf(
                    ActivityInfo().apply {
                        packageName = target.packageName
                        name = target.activityName
                        exported = true
                        applicationInfo = ApplicationInfo().apply { packageName = target.packageName }
                    }
                )
            }
        )
    }

    private fun invokeLaunch(activity: AppsActivity, app: AppInfo) {
        AppsActivity::class.java.getDeclaredMethod("lanzarApp", AppInfo::class.java)
            .apply { isAccessible = true }
            .invoke(activity, app)
    }
}
