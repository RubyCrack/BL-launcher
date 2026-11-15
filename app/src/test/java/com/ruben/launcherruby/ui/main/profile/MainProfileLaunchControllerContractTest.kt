package com.ruben.launcherruby.ui.main.profile

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.activities.AdminActivity
import com.ruben.launcherruby.ui.activities.HomeActivity
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MainProfileLaunchControllerContractTest {

    @Test
    fun invalidProfileIsRejectedWithoutMutatingActiveProfile() {
        val fixture = Robolectric.buildActivity(AppCompatActivity::class.java).create().start().resume()
        val activity = fixture.get()
        val prefs = activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(Prefs.Key.PERFIL_ACTIVO, ProfilePrefsManager.PROFILE_RUBEN).commit()
        val profilePrefs = ProfilePrefsManager(activity)
        val controller = MainProfileLaunchController(activity, prefs, profilePrefs)
        try {
            assertFalse(controller.launchProfile("invalid_profile"))
            assertFalse(controller.isLaunchPending)
            assertEquals(ProfilePrefsManager.PROFILE_RUBEN, profilePrefs.activeProfile)
        } finally {
            controller.cancelPendingLaunch()
            fixture.pause().stop().destroy()
        }
    }

    @Test
    fun supportedProfilePersistsSelectionAndLaunchesHome() {
        val fixture = Robolectric.buildActivity(AdminActivity::class.java).create().start().resume()
        val activity = fixture.get()
        val prefs = activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(Prefs.Key.PKG_PAPA, activity.packageName).commit()
        val profilePrefs = ProfilePrefsManager(activity)
        val controller = MainProfileLaunchController(activity, prefs, profilePrefs)
        try {
            assertTrue(controller.launchProfile(ProfilePrefsManager.PROFILE_PAPA))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (controller.isLaunchPending && System.nanoTime() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            assertEquals(ProfilePrefsManager.PROFILE_PAPA, profilePrefs.activeProfile)
            val started = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull(started)
            assertEquals(HomeActivity::class.java.name, started.component?.className)
        } finally {
            controller.cancelPendingLaunch()
            fixture.pause().stop().destroy()
        }
    }
}
