package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.Manifest
import android.content.pm.PackageManager
import android.view.View
import com.ruben.launcherruby.R
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabGeneralPermisosBinding
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PermissionSettingsRouteRegressionTest {
    class Host : AppCompatActivity() {
        val attempts = mutableListOf<String?>()
        var rejectAll = false
        var blockedAction: String? = null
        var rationale = false
        override fun shouldShowRequestPermissionRationale(permission: String) = rationale
        override fun onCreate(state: Bundle?) {
            setTheme(androidx.appcompat.R.style.Theme_AppCompat)
            super.onCreate(state)
        }
        override fun startActivity(intent: Intent) {
            attempts += intent.action
            if (rejectAll || intent.action == blockedAction) throw ActivityNotFoundException("OEM screen absent")
        }
    }

    @Test fun firstRequestAndCancelledResultsDoNotRouteToAndroid() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        Robolectric.buildActivity(Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val binding = TabGeneralPermisosBinding.inflate(host.layoutInflater)
            val controller = SettingsPermissionsController(host, ProfilePrefsManager(host))
            controller.bind(binding)
            assertEquals(host.getString(R.string.settings_permission_pending), binding.estadoAudio.text)
            binding.btnAudio.performClick()
            assertTrue(host.attempts.isEmpty())
            controller.onRequestPermissionsResult(2002, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf())
            controller.bind(binding)
            assertEquals(host.getString(R.string.settings_permission_activate), binding.btnAudio.text)
        }
    }

    @Test fun deniedResultsUseRationaleAndPersistTheAndroidRouteAcrossControllers() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        Robolectric.buildActivity(Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val binding = TabGeneralPermisosBinding.inflate(host.layoutInflater)
            val profiles = ProfilePrefsManager(host)
            SettingsPermissionsController(host, profiles).onRequestPermissionsResult(
                2002, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(PackageManager.PERMISSION_DENIED))
            val controller = SettingsPermissionsController(host, profiles)
            host.rationale = true
            controller.bind(binding)
            assertEquals(host.getString(R.string.settings_permission_activate), binding.btnAudio.text)
            binding.btnAudio.performClick()
            assertTrue(host.attempts.isEmpty())
            host.rationale = false
            controller.bind(binding)
            assertEquals(host.getString(R.string.settings_permission_android), binding.estadoAudio.text)
            assertEquals(host.getString(R.string.settings_permission_open_android), binding.btnAudio.text)
            binding.btnAudio.performClick()
            assertEquals(listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS), host.attempts)
            host.attempts.clear()
            binding.btnGrantAllPermissions.performClick()
            assertEquals(listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS), host.attempts)
        }
    }

    @Test fun liveGrantOverridesOldDenialAndHidesTheAction() {
        Robolectric.buildActivity(Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val controller = SettingsPermissionsController(host, ProfilePrefsManager(host))
            controller.onRequestPermissionsResult(2002, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(PackageManager.PERMISSION_DENIED))
            shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
            val binding = TabGeneralPermisosBinding.inflate(host.layoutInflater)
            controller.bind(binding)
            assertEquals(host.getString(R.string.settings_permission_granted), binding.estadoAudio.text)
            assertEquals(binding.estadoAudio.text, binding.estadoAudio.contentDescription)
            assertEquals(View.GONE, binding.btnAudio.visibility)
        }
    }

    @Test fun specialPermissionRoutesRecoverAndContainTheLastFailure() {
        Robolectric.buildActivity(Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val binding = TabGeneralPermisosBinding.inflate(host.layoutInflater)
            host.setContentView(binding.root)
            SettingsPermissionsController(host, ProfilePrefsManager(host)).bind(binding)
            val routes = listOf(
                binding.rowNotificaciones to Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                binding.rowBattery to Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                binding.rowOverlay to Settings.ACTION_MANAGE_OVERLAY_PERMISSION
            )
            for ((row, action) in routes) {
                host.blockedAction = action
                host.attempts.clear()
                row.performClick()
                assertEquals(listOf(action, Settings.ACTION_APPLICATION_DETAILS_SETTINGS), host.attempts)
                host.rejectAll = true
                host.attempts.clear()
                row.performClick()
                assertEquals(listOf(action, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Settings.ACTION_SETTINGS), host.attempts)
                host.rejectAll = false
            }
            host.rejectAll = true
            host.attempts.clear()
            binding.btnOpenNativeSettings.performClick()
            assertEquals(listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Settings.ACTION_SETTINGS), host.attempts)
        }
    }
}
