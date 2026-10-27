package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.graphics.drawable.BitmapDrawable
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.TabConnectionsObdBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsObdLayoutContractTest {
    @Test fun obdActivationPersistsAndDisablesActionsWithoutStartingAnySearch() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val activityOwner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = activityOwner.get()
        val profiles = ProfilePrefsManager(activity)
        val guard = DrivingActionGuard(activity)
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, profiles), guard, {}, {})
        val binding = TabConnectionsObdBinding.inflate(activity.layoutInflater)
        profiles.remove(Prefs.Key.OBD_ENABLED)
        try {
            controller.bind(binding)
            assertFalse(binding.switchObdEnabled.isChecked)
            assertFalse(binding.btnObdSearch.isEnabled)
            assertEquals(activity.getString(R.string.settings_obd_disabled), binding.obdStatus.text.toString())
            binding.switchObdEnabled.isChecked = true
            assertTrue(profiles.getBoolean(Prefs.Key.OBD_ENABLED, false))
            assertTrue(binding.btnObdSearch.isEnabled)
            assertFalse(binding.btnObdDisconnect.isEnabled)
            controller.pause()
            controller.bind(binding)
            assertTrue(binding.switchObdEnabled.isChecked)
            binding.switchObdEnabled.isChecked = false
            assertFalse(profiles.getBoolean(Prefs.Key.OBD_ENABLED, true))
            assertFalse(binding.btnObdSearch.isEnabled)
            assertFalse(binding.btnObdClassic.isEnabled)
            assertFalse(binding.btnObdBle.isEnabled)
            assertFalse(binding.btnObdDisconnect.isEnabled)
            assertEquals(0, binding.obdDevices.childCount)
        } finally {
            controller.pause(); guard.close(); profiles.remove(Prefs.Key.OBD_ENABLED)
            activityOwner.pause().stop().destroy(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun obdRowsUseOriginalBlackAssetOnlyInLightAndRemoveItForOtherDevices() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val row = LayoutInflater.from(context).inflate(R.layout.item_obd_device, FrameLayout(context), false) as TextView
        for ((light, expected) in listOf(true to R.drawable.obd_b, false to R.drawable.obd_w)) {
            SettingsObdController.applyObdIcon(row, true, light)
            val actual = row.compoundDrawablesRelative[0] as BitmapDrawable
            val asset = ContextCompat.getDrawable(context, expected) as BitmapDrawable
            assertTrue(actual.bitmap.sameAs(asset.bitmap))
            assertTrue(actual.bounds.width() >= (48 * context.resources.displayMetrics.density).toInt())
            assertEquals(actual.bounds.width(), actual.bounds.height())
        }
        SettingsObdController.applyObdIcon(row, false, false)
        assertNull(row.compoundDrawablesRelative[0])
        assertEquals(0, row.compoundDrawablePadding)
    }

    @Test fun controlsRemainLargeAndReadableInLightAndDarkWithLargeFonts() {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { fontScale = 1.3f }
        val context = ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        val previous = profiles.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        try {
            for (theme in ThemeManager.themeNames) {
                profiles.putString(Prefs.Key.UI_THEME, theme)
                val styler = SettingsUiStyler(context, profiles)
                val host = SettingsTabHostController(context, profiles, styler)
                val parent = FrameLayout(context)
                lateinit var binding: TabConnectionsObdBinding
                host.show(parent, "obd", R.layout.tab_connections_obd, onShow = {
                    binding = TabConnectionsObdBinding.bind(it)
                    styler.applySegmentOptionState(binding.btnObdBle, true)
                    null
                }, init = {})
                val row = LayoutInflater.from(context).inflate(R.layout.item_obd_device, binding.obdDevices, false) as TextView
                row.text = context.getString(R.string.settings_obd_device_row, "IOS-Vlink", "BLE", "AB:CD",
                    context.getString(R.string.settings_obd_device_candidate, "−65 dBm"))
                row.contentDescription = row.text
                SettingsObdController.applyObdIcon(row, true, theme == "Light")
                binding.obdDevices.addView(row)
                styler.applyCommonTabStyle(row)
                styler.applyLightThemeContrast(row)
                val density = context.resources.displayMetrics.density
                parent.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
                for (button in listOf(binding.switchObdEnabled, binding.btnObdClassic, binding.btnObdBle, binding.btnObdSearch,
                    binding.btnObdDisconnect, binding.btnObdBluetoothSettings, binding.btnObdExport, row)) {
                    assertTrue(button.height >= (64 * density).toInt())
                    assertTrue(button.width >= (64 * density).toInt())
                    assertFalse(button.includeFontPadding)
                    assertTrue(button.text.isNotBlank() && button.isFocusable && button.isClickable)
                    assertTrue("Clipped label $theme: ${button.text}",
                        button.layout.getLineBottom(button.lineCount - 1) <= button.height - button.compoundPaddingTop - button.compoundPaddingBottom)
                }
                assertTrue(binding.btnObdBle.isSelected)
                val controls = SettingsControlStyler(context, profiles)
                val surface = controls.backgroundColor(binding.btnObdSearch)!!
                val background = ColorUtils.compositeColors(surface, SettingsPalettePolicy.forTheme(theme)?.backgroundPrimary ?: android.graphics.Color.BLACK)
                assertTrue("Action contrast $theme", ColorUtils.calculateContrast(binding.btnObdSearch.currentTextColor, background) >= 4.5)
                host.clear()
            }
        } finally { profiles.putString(Prefs.Key.UI_THEME, previous) }
    }

    @Test fun tabChangeCancelsOwnerAndOldCleanupCannotReleaseAReboundView() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val activityOwner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = activityOwner.get()
        val profiles = ProfilePrefsManager(activity)
        val styler = SettingsUiStyler(activity, profiles)
        val guard = DrivingActionGuard(activity)
        val controller = SettingsObdController(activity, styler, guard, {}, {})
        val host = SettingsTabHostController(activity, profiles, styler)
        val parent = FrameLayout(activity)
        lateinit var binding: TabConnectionsObdBinding
        lateinit var owner: Job
        try {
            host.show(parent, "obd", R.layout.tab_connections_obd, onShow = {
                binding = TabConnectionsObdBinding.bind(it)
                controller.bind(binding).also { owner = it }
            }, init = {})
            assertTrue(owner.isActive)
            host.show(parent, "radio", R.layout.tab_general_radio, init = {})
            assertTrue(owner.isCancelled)
            runCurrent()
            assertFalse(binding.btnObdSearch.hasOnClickListeners())
            controller.bind(binding)
            controller.pause()
            val fresh = controller.bind(binding)
            runCurrent()
            assertTrue(fresh.isActive)
            assertTrue(binding.btnObdSearch.hasOnClickListeners())
            assertTrue(binding.btnObdBle.isSelected)
            activityOwner.pause().stop().destroy()
            runCurrent()
            assertTrue(fresh.isCancelled)
            assertFalse(binding.btnObdSearch.hasOnClickListeners())
        } finally {
            controller.pause(); host.clear(); guard.close()
            if (!activity.isDestroyed) activityOwner.pause().stop().destroy()
            Dispatchers.resetMain()
        }
    }
}
