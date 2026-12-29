package com.ruben.launcherruby.ui.main.profile

import android.app.Application
import android.content.Context
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.SharedPreferencesProfileSessionStore
import com.ruben.launcherruby.ui.activities.AdminActivity
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.activities.MainActivity
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    fun malformedSessionAndProfileFieldsKeepTheSelectorUsable() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val profiles = ProfilePrefsManager(app)
        prefs.edit().clear().commit()
        assertEquals(Prefs.Default.PERFIL_POR_DEFECTO, profiles.defaultProfile)
        prefs.edit()
            .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
            .putInt(Prefs.Key.SESION_ACTIVA, 1)
            .putString(Prefs.Key.SESION_CONFIRMADA, "true")
            .putBoolean(Prefs.Key.SESION_BOOT_ID, true)
            .putInt(Prefs.Key.PERFIL_POR_DEFECTO, 2)
            .putInt(Prefs.Key.NOMBRE_PAPA, 42)
            .putInt(Prefs.Key.FOTO_RUBEN, 42)
            .putString(Prefs.Key.NOMBRE_RUBEN, "Alex")
            .commit()
        assertEquals(ProfilePrefsManager.PROFILE_NONE, profiles.defaultProfile)
        val session = SharedPreferencesProfileSessionStore(prefs)
        assertNull(session.activeProfile)
        assertFalse(session.confirmed)
        assertNull(session.bootId)

        val fixture = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        try {
            val selector = fixture.get()
            assertEquals(selector.getString(R.string.nombre_papa_default),
                selector.findViewById<TextView>(R.id.txtNombrePapa).text.toString())
            assertEquals("Alex", selector.findViewById<TextView>(R.id.txtNombreRuben).text.toString())
            assertNull(Shadows.shadowOf(selector).nextStartedActivity)
        } finally {
            fixture.pause().stop().destroy()
        }
    }

    @Test
    fun homeActivityRoutesMalformedDefaultProfileToSelector() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear()
            .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
            .putInt(Prefs.Key.PERFIL_POR_DEFECTO, 2)
            .putInt(Prefs.Key.PKG_PAPA, 42)
            .commit()
        val launchIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_HOME)
        val fixture = Robolectric.buildActivity(HomeActivity::class.java, launchIntent).create()
        try {
            val started = Shadows.shadowOf(fixture.get()).nextStartedActivity
            assertNotNull(started)
            assertEquals(MainActivity::class.java.name, started.component?.className)
        } finally {
            fixture.destroy()
        }
    }

    @Test
    fun supportedProfilePersistsSelectionAndLaunchesHome() = assertLaunchesHome(false)

    @Test
    fun invalidPackageTypeFallsBackToHome() = assertLaunchesHome(true)

    private fun assertLaunchesHome(malformed: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().clear().apply {
            if (malformed) putInt(Prefs.Key.PKG_PAPA, 42)
            else putString(Prefs.Key.PKG_PAPA, app.packageName)
        }.commit()
        val fixture = Robolectric.buildActivity(AdminActivity::class.java).create().start().resume()
        val activity = fixture.get()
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
