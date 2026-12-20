package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.R
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.TabGeneralPermisosBinding
import com.ruben.launcherruby.ui.activities.HomeActivity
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

    @Test fun statusBadgesMeetTextContrastAcrossThemes() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        Robolectric.buildActivity(Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val profiles = ProfilePrefsManager(host)
            val controller = SettingsPermissionsController(host, profiles)
            val binding = TabGeneralPermisosBinding.inflate(host.layoutInflater)
            val previousTheme = profiles.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
            try {
                controller.bind(binding)
                for (theme in ThemeManager.themeNames) {
                    profiles.putString(Prefs.Key.UI_THEME, theme)
                    SettingsUiStyler(host, profiles).applyLightThemeContrast(binding.root)
                    val controls = SettingsControlStyler(host, profiles)
                    val base = SettingsPalettePolicy.forTheme(theme)?.backgroundPrimary ?: Color.BLACK
                    listOf(
                        "pending" to (binding.rowAudio to binding.estadoAudio),
                        "granted" to (binding.rowUbicacion to binding.estadoUbicacion)
                    ).forEach { (state, pair) ->
                        val (row, badge) = pair
                        val rowColor = requireNotNull(controls.backgroundColor(row))
                        val rowSurface = ColorUtils.compositeColors(rowColor, base)
                        val chip = (badge.background as GradientDrawable).color!!.defaultColor
                        val surface = ColorUtils.compositeColors(chip, rowSurface)
                        assertTrue("$state permission contrast in $theme",
                            ColorUtils.calculateContrast(badge.currentTextColor, surface) >= 4.5)
                    }
                }
            } finally {
                profiles.putString(Prefs.Key.UI_THEME, previousTheme)
            }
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
            shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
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

    @Test fun launcherChoiceOpensAndroidSettingsAndRefreshesFromTheResolvedHome() {
        Robolectric.buildActivity(Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val binding = TabGeneralPermisosBinding.inflate(host.layoutInflater)
            val controller = SettingsPermissionsController(host, ProfilePrefsManager(host))
            val home = ComponentName(host, HomeActivity::class.java)
            host.packageManager.setComponentEnabledSetting(
                home, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP
            )
            controller.bind(binding)
            assertEquals(host.getString(R.string.settings_default_launcher_inactive), binding.estadoDefaultLauncher.text)

            val row = binding.rowDefaultLauncher
            val width = (200 * host.resources.displayMetrics.density).toInt()
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            val title = row.getChildAt(0)
            assertEquals(row.width - row.paddingStart - row.paddingEnd, title.width)
            assertTrue(binding.btnDefaultLauncher.top >= binding.estadoDefaultLauncher.bottom)

            binding.btnDefaultLauncher.performClick()
            assertEquals(listOf(Settings.ACTION_HOME_SETTINGS), host.attempts)

            host.blockedAction = Settings.ACTION_HOME_SETTINGS
            host.attempts.clear()
            binding.rowDefaultLauncher.performClick()
            assertEquals(listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), host.attempts)

            host.packageManager.setComponentEnabledSetting(
                home, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP
            )
            controller.bind(binding)
            assertEquals(host.getString(R.string.settings_default_launcher_active), binding.estadoDefaultLauncher.text)
            assertEquals(View.VISIBLE, binding.btnDefaultLauncher.visibility)
        }
    }

    @Test fun grantAllRequestsCoarseLocationAndPromptablePermissionsDespitePermanentDenial() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
        Robolectric.buildActivity(Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val binding = TabGeneralPermisosBinding.inflate(host.layoutInflater)
            val profiles = ProfilePrefsManager(host)
            val controller = SettingsPermissionsController(host, profiles)
            controller.onRequestPermissionsResult(
                2002, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(PackageManager.PERMISSION_DENIED)
            )
            host.rationale = false
            controller.bind(binding)

            binding.btnGrantAllPermissions.performClick()

            val request = shadowOf(host).lastRequestedPermission
            assertNotNull(request)
            assertEquals(2005, request.requestCode)
            val requested = request.requestedPermissions.toList()
            assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in requested)
            assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in requested)
            assertFalse(Manifest.permission.RECORD_AUDIO in requested)
            assertTrue(host.attempts.isEmpty())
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
