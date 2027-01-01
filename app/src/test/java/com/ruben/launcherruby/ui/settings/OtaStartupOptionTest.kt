package com.ruben.launcherruby.ui.settings

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.widget.CompoundButton
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.ruben.launcherruby.BuildConfig
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.PrefsScope
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.updater.OtaChannel
import com.ruben.launcherruby.core.updater.OtaRelease
import com.ruben.launcherruby.core.updater.OtaState
import com.ruben.launcherruby.core.updater.OtaUpdateNotifications
import com.ruben.launcherruby.core.updater.OtaUpdater
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Test fun switchingChannelsClearsTheNotificationFromThePreviousChannel() {
        val owner = Robolectric.buildActivity(Host::class.java).setup()
        val activity = owner.get()
        val guard = DrivingActionGuard(activity)
        val controller = SettingsGeneralController(activity, {}, {}, {}, "test", guard,
            SettingsUiStyler(activity, ProfilePrefsManager(activity)))
        val binding = TabGeneralUpdateBinding.inflate(activity.layoutInflater)
        val preferences = activity.getSharedPreferences(Prefs.FILE, 0)
        val notifications = shadowOf(activity.getSystemService(NotificationManager::class.java))
        val beta = OtaRelease(99999, "99.0.0-beta", "", "https://example.invalid/update.apk",
            100, "a".repeat(64), prerelease = true)
        try {
            preferences.edit().putString(Prefs.Key.OTA_CHANNEL, OtaChannel.BETA.storedValue).commit()
            controller.bindUpdate(binding)
            assertEquals(OtaChannel.BETA, OtaUpdater.channel)
            OtaUpdateNotifications.showStatus(activity, OtaState(OtaState.Phase.READY, release = beta))

            binding.btnUpdateBetaChannel.performClick()
            assertNotNull(notifications.getNotification(OtaUpdateNotifications.STATUS_ID))

            binding.btnUpdateStableChannel.performClick()
            assertEquals(OtaChannel.STABLE, OtaUpdater.channel)
            assertNull(notifications.getNotification(OtaUpdateNotifications.STATUS_ID))
        } finally {
            OtaUpdateNotifications.clearStatus(activity)
            controller.dismissDialogs()
            OtaUpdater.selectChannel(OtaChannel.STABLE)
            preferences.edit().remove(Prefs.Key.OTA_CHANNEL).commit()
            guard.close()
            owner.pause().stop().destroy()
        }
    }

    @Test fun openingUpdatesDuringStartupCheckRestoresLocalCacheOnceAfterIdle() {
        val owner = Robolectric.buildActivity(Host::class.java).setup()
        val activity = owner.get()
        val guard = DrivingActionGuard(activity)
        val controller = SettingsGeneralController(activity, {}, {}, {}, "test", guard,
            SettingsUiStyler(activity, ProfilePrefsManager(activity)))
        val binding = TabGeneralUpdateBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        val state = MutableStateFlow(OtaState(OtaState.Phase.CHECKING))
        val recoveryMessage = "No se pudo recuperar el APK."
        val main = shadowOf(Looper.getMainLooper())
        mockkObject(OtaUpdater)
        try {
            every { OtaUpdater.state } returns state
            every { OtaUpdater.channel } returns OtaChannel.STABLE
            coEvery { OtaUpdater.restoreVerifiedApk(any()) } coAnswers {
                if (state.value.phase == OtaState.Phase.IDLE) {
                    state.value = state.value.copy(message = recoveryMessage)
                }
            }
            controller.observeUpdate(binding)
            main.idle()

            state.value = OtaState(message = "No se pudo consultar GitHub.")
            main.idle()

            assertEquals(recoveryMessage, binding.txtUpdateStatus.text.toString())
            coVerify(exactly = 1) { OtaUpdater.restoreVerifiedApk(activity.applicationContext) }
        } finally {
            controller.dismissDialogs()
            guard.close()
            owner.pause().stop().destroy()
            main.idle()
            unmockkObject(OtaUpdater)
        }
    }

    @Test fun sameVersionBuildsStayDistinctAndProgressDoesNotRebindThePauseButton() {
        val owner = Robolectric.buildActivity(Host::class.java).setup()
        val activity = owner.get()
        val guard = DrivingActionGuard(activity)
        val controller = SettingsGeneralController(activity, {}, {}, {}, BuildConfig.VERSION_NAME, guard,
            SettingsUiStyler(activity, ProfilePrefsManager(activity)))
        val binding = TabGeneralUpdateBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        val newerCode = BuildConfig.VERSION_CODE + 1L
        val release = OtaRelease(newerCode, BuildConfig.VERSION_NAME, "Cambios",
            "https://example.invalid/update.apk", 100, "a".repeat(64), true)
        val state = MutableStateFlow(OtaState(OtaState.Phase.DOWNLOADING, progress = 10, release = release))
        val main = shadowOf(Looper.getMainLooper())
        mockkObject(OtaUpdater)
        try {
            every { OtaUpdater.state } returns state
            every { OtaUpdater.channel } returns OtaChannel.BETA
            every { OtaUpdater.selectChannel(any()) } returns false
            controller.bindUpdate(binding)
            controller.observeUpdate(binding)
            main.idle()
            assertTrue(binding.txtVersionInstalada.text.contains("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"))
            assertTrue(binding.txtUpdateReleaseHeader.text.contains("${release.versionName} ($newerCode)"))
            assertEquals(activity.getString(R.string.settings_update_pause), binding.btnUpdateAction.text.toString())
            var writes = 0
            binding.btnUpdateAction.doAfterTextChanged { writes++ }
            state.value = state.value.copy(progress = 20, message = "20 %")
            main.idle()
            assertEquals(20, binding.updateProgress.progress)
            assertEquals("20 %", binding.txtUpdateStatus.text.toString())
            assertEquals(0, writes)
            state.value = state.value.copy(phase = OtaState.Phase.PAUSED)
            main.idle()
            assertEquals(activity.getString(R.string.settings_update_resume), binding.btnUpdateAction.text.toString())
        } finally {
            controller.dismissDialogs()
            guard.close()
            owner.pause().stop().destroy()
            main.idle()
            unmockkObject(OtaUpdater)
        }
    }
}
