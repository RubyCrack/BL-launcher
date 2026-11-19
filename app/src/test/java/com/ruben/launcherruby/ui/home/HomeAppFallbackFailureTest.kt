package com.ruben.launcherruby.ui.home

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeAppFallbackFailureTest {
    class UnavailableBrowserActivity : AppCompatActivity() {
        var denied = false
        var attemptedUrl: String? = null
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_LauncherRuby)
            super.onCreate(savedInstanceState)
        }
        override fun startActivity(intent: Intent) {
            attemptedUrl = intent.dataString
            if (denied) throw SecurityException("blocked")
            throw ActivityNotFoundException("No browser")
        }
    }

    @Test fun absentBrowserDoesNotCloseHome() = verifyFailure(false)
    @Test fun blockedBrowserDoesNotCloseHome() = verifyFailure(true)

    @Test fun discoveryFailureShowsToastAndClearsSelectionJob() = runTest {
        mockkObject(AppRegistryManager)
        coEvery { AppRegistryManager.loadPackageApps(any()) } throws RuntimeException("PM dead")
        val host = Robolectric.buildActivity(UnavailableBrowserActivity::class.java).setup()
        val activity = host.get()
        val controller = HomeAppFallbackController(activity, this, ProfilePrefsManager(activity))
        try {
            controller.launchOrSelect("Buscador", "missing.package", {})
            val jobField = HomeAppFallbackController::class.java.getDeclaredField("selectionJob")
                .apply { isAccessible = true }
            (jobField.get(controller) as Job).join()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(jobField.get(controller))
            assertNull(HomeAppFallbackController::class.java.getDeclaredField("activeDialog")
                .apply { isAccessible = true }.get(controller))
            assertFalse(activity.isFinishing)
            assertEquals(activity.getString(R.string.settings_apps_failed), ShadowToast.getTextOfLatestToast())
        } finally {
            controller.dismissDialogs()
            host.pause().stop().destroy()
            unmockkObject(AppRegistryManager)
        }
    }

    private fun verifyFailure(denied: Boolean) = runTest {
        val host = Robolectric.buildActivity(UnavailableBrowserActivity::class.java).setup()
        val activity = host.get().apply { this.denied = denied }
        shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).grantPermissions(
            "${activity.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        )
        val controller = HomeAppFallbackController(activity, this, ProfilePrefsManager(activity))
        var selected: String? = null
        try {
            controller.launchOrSelect("Buscador", "missing.package", { selected = it }, "https://example.invalid")
            val job = HomeAppFallbackController::class.java.getDeclaredField("selectionJob").apply { isAccessible = true }
                .get(controller) as Job
            job.join()
            val dialog = HomeAppFallbackController::class.java.getDeclaredField("activeDialog").apply { isAccessible = true }
                .get(controller) as AlertDialog
            val adapter = dialog.findViewById<RecyclerView>(R.id.rvAppList)!!.adapter!!
            @Suppress("UNCHECKED_CAST")
            val select = adapter.javaClass.getDeclaredField("onSelected").apply { isAccessible = true }
                .get(adapter) as (String, String) -> Unit
            select("Missing browser", "missing.package")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("missing.package", selected)
            assertEquals("https://example.invalid", activity.attemptedUrl)
            assertFalse(activity.isFinishing)
            assertFalse(dialog.isShowing)
            assertEquals("No se pudo abrir el buscador", ShadowToast.getTextOfLatestToast())
        } finally { controller.dismissDialogs(); host.pause().stop().destroy() }
    }
}
