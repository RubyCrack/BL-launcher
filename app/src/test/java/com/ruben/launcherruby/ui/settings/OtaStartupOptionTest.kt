package com.ruben.launcherruby.ui.settings

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.widget.CompoundButton
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.PrefsScope
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaStartupOptionTest {
    class Host : AppCompatActivity() {
        override fun onCreate(state: Bundle?) { setTheme(R.style.Theme_LauncherRuby); super.onCreate(state) }
    }

    @Test fun optionIsOffByDefaultAndSharedAcrossProfiles() {
        val owner = Robolectric.buildActivity(Host::class.java).setup()
        val activity = owner.get()
        val profiles = ProfilePrefsManager(activity)
        val preferences = activity.getSharedPreferences(Prefs.FILE, 0)
        preferences.edit().remove(Prefs.Key.OTA_PREPARE_ON_START).commit()
        val guard = DrivingActionGuard(activity)
        val controller = SettingsGeneralController(activity, {}, {}, {}, "test", guard, SettingsUiStyler(activity, profiles))
        val binding = TabGeneralUpdateBinding.inflate(activity.layoutInflater)
        try {
            profiles.setActiveProfile("PAPA")
            controller.bindUpdate(binding)
            assertFalse(binding.switchPrepareUpdates.isChecked)
            binding.switchPrepareUpdates.isChecked = true
            assertTrue(preferences.getBoolean(Prefs.Key.OTA_PREPARE_ON_START, false))
            profiles.setActiveProfile("RUBEN")
            controller.bindUpdate(binding)
            assertTrue(binding.switchPrepareUpdates.isChecked)
            assertFalse(PrefsScope.isProfile(Prefs.Key.OTA_PREPARE_ON_START))
            assertNull(shadowOf(activity).lastRequestedPermission)
        } finally {
            preferences.edit().remove(Prefs.Key.OTA_PREPARE_ON_START).commit()
            controller.dismissDialogs()
            guard.close()
            owner.pause().stop().destroy()
        }
    }

    @Test fun enablingOnNewerAndroidRequestsNotificationPermission() {
        val owner = Robolectric.buildActivity(Host::class.java).setup()
        val activity = owner.get()
        val prefs = activity.getSharedPreferences(Prefs.FILE, 0)
        prefs.edit().remove(Prefs.Key.OTA_PREPARE_ON_START).commit()
        val guard = DrivingActionGuard(activity)
        val controller = SettingsGeneralController(activity, {}, {}, {}, "test", guard,
            SettingsUiStyler(activity, ProfilePrefsManager(activity)))
        val binding = TabGeneralUpdateBinding.inflate(activity.layoutInflater)
        controller.bindUpdate(binding)
        val listener = ReflectionHelpers.getField<CompoundButton.OnCheckedChangeListener>(
            binding.switchPrepareUpdates, "mOnCheckedChangeListener")
        val sdk = Build.VERSION.SDK_INT
        try {
            // Exercise the permission branch without downloading another Robolectric Android image.
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 33)
            listener.onCheckedChanged(binding.switchPrepareUpdates, true)
            assertArrayEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(activity).lastRequestedPermission.requestedPermissions)
            assertEquals(2011, shadowOf(activity).lastRequestedPermission.requestCode)
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
            prefs.edit().remove(Prefs.Key.OTA_PREPARE_ON_START).commit()
            controller.dismissDialogs()
            guard.close()
            owner.pause().stop().destroy()
        }
    }
}
