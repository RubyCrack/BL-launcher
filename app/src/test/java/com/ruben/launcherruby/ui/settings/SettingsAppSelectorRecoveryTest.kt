package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesAutomationBinding
import com.ruben.launcherruby.databinding.TabFeaturesGeneralBinding
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsAppSelectorRecoveryTest {
    private fun withSelector(test: (AppCompatActivity, ProfilePrefsManager, SettingsAppSelectorController) -> Unit) {
        mockkObject(AppRegistryManager)
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        val activity = host.get()
        val prefs = ProfilePrefsManager(activity)
        try {
            test(activity, prefs, SettingsAppSelectorController(activity, prefs, activity.lifecycleScope, Dispatchers.Unconfined))
        } finally {
            host.pause().stop().destroy()
            unmockkObject(AppRegistryManager)
        }
    }

    @Test fun failedQueryCanRetryWithoutChangingSavedSelection() = withSelector { activity, prefs, selector ->
        prefs.putString(Prefs.Key.PKG_NAV, "saved.nav")
        var fail = true
        coEvery { AppRegistryManager.loadPackageApps(any()) } answers {
            if (fail) throw SecurityException("OEM query rejected") else emptyList()
        }
        val binding = TabFeaturesGeneralBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        selector.bindFeatureGeneralApps(binding)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(activity.getString(R.string.settings_apps_failed), binding.txtNavAppSeleccionada.text.toString())
        assertEquals(activity.getString(R.string.settings_apps_retry), binding.btnSeleccionarNavApp.text.toString())
        assertEquals("saved.nav", prefs.getString(Prefs.Key.PKG_NAV, ""))
        fail = false
        binding.btnSeleccionarNavApp.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(activity.getString(R.string.settings_apps_empty), binding.txtNavAppSeleccionada.text.toString())
        assertEquals(activity.getString(R.string.settings_change_app), binding.btnSeleccionarNavApp.text.toString())
        assertEquals("saved.nav", prefs.getString(Prefs.Key.PKG_NAV, ""))
    }

    @Test fun loadingIsVisibleAndCancellationIsNotReportedAsFailure() = withSelector { activity, _, selector ->
        val gate = CompletableDeferred<List<Pair<String, String>>>()
        coEvery { AppRegistryManager.loadPackageApps(any()) } coAnswers { gate.await() }
        val binding = TabFeaturesGeneralBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        val job = selector.bindFeatureGeneralApps(binding)
        assertEquals(activity.getString(R.string.settings_apps_loading), binding.txtNavAppSeleccionada.text.toString())
        gate.cancel(CancellationException("screen closed"))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(job.isCancelled)
        assertNotEquals(activity.getString(R.string.settings_apps_failed), binding.txtNavAppSeleccionada.text.toString())
    }

    @Test fun choosingAnotherSlotRestoresTheCancelledLoadingLabel() = withSelector { activity, _, selector ->
        coEvery { AppRegistryManager.loadPackageApps(any()) } returns emptyList()
        val binding = TabFeaturesGeneralBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        selector.bindFeatureGeneralApps(binding)
        val gate = CompletableDeferred<List<Pair<String, String>>>()
        coEvery { AppRegistryManager.loadPackageApps(any()) } coAnswers { gate.await() }
        binding.btnSeleccionarNavApp.performClick()
        assertEquals(activity.getString(R.string.settings_apps_loading), binding.txtNavAppSeleccionada.text.toString())
        binding.btnSeleccionarPhoneApp.performClick()
        assertEquals(activity.getString(R.string.settings_apps_empty), binding.txtNavAppSeleccionada.text.toString())
        selector.dismissDialogs()
        assertEquals(activity.getString(R.string.settings_apps_empty), binding.txtPhoneAppSeleccionada.text.toString())
    }

    @Test fun automationExplainsDisabledMissingAndOrderedAvailableApps() = withSelector { activity, prefs, selector ->
        coEvery { AppRegistryManager.loadPackageApps(any()) } returns listOf("Maps" to "nav", "Music" to "music")
        prefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false)
        prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "missing")
        prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_2, "")
        val binding = TabFeaturesAutomationBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        selector.bindAutomationApps(binding)
        assertEquals(activity.getString(R.string.settings_auto_start_disabled), binding.txtAutoStartSummary.text.toString())
        binding.switchAutoLaunchApps.isChecked = true
        assertEquals(activity.getString(R.string.settings_auto_start_empty), binding.txtAutoStartSummary.text.toString())
        assertEquals("missing", prefs.getString(Prefs.Key.AUTO_LAUNCH_APP_1, ""))
        prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_1, "nav")
        prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_2, "music")
        selector.bindAutomationApps(binding)
        assertEquals("Orden de inicio: Maps → Music", binding.txtAutoStartSummary.text.toString())
        prefs.putString(Prefs.Key.AUTO_LAUNCH_APP_2, "nav")
        selector.bindAutomationApps(binding)
        assertEquals("Orden de inicio: Maps", binding.txtAutoStartSummary.text.toString())
    }
}
