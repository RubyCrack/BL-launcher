package com.ruben.launcherruby.ui.main.profile

import android.app.Application
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.view.LayoutInflater
import android.widget.ImageView
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.databinding.TabUserProfileBinding
import com.ruben.launcherruby.ui.activities.AdminActivity
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.ui.settings.SettingsImageController
import com.ruben.launcherruby.ui.settings.SettingsPalettePolicy
import com.ruben.launcherruby.ui.settings.SettingsResetController
import com.ruben.launcherruby.ui.settings.SettingsUserController
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MainProfileControllersTest {

    @Test
    fun photoControllerDetachesImageViewBeforeRecyclingCachedBitmapOnClear() {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.cacheDir, "photo-clear-${UUID.randomUUID()}.png")
        val initial = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var wasRecycledWhenFallbackBound = true
        val view = object : ImageView(context) {
            override fun setImageResource(resId: Int) {
                super.setImageResource(resId)
                wasRecycledWhenFallbackBound = initial.isRecycled
            }
        }
        try {
            file.outputStream().use { assertTrue(initial.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val controller = MainProfilePhotoController(scope, Dispatchers.Main.immediate) { _, _ -> initial }

            controller.show(ProfilePhotoSlot.PAPA, file.path, 4, view, R.drawable.ic_sidebar_user) { true }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertFalse(initial.isRecycled)

            controller.show(ProfilePhotoSlot.PAPA, null, 4, view, R.drawable.ic_sidebar_user) { true }
            assertFalse("Cached bitmap must not be recycled before ImageView detaches", wasRecycledWhenFallbackBound)
            assertTrue(initial.isRecycled)
            controller.release()
        } finally {
            scope.cancel()
            file.delete()
            if (!initial.isRecycled) initial.recycle()
        }
    }

    @Test
    fun missingExternalPackageRecoversToInternalHome() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(Prefs.Key.PKG_PAPA, "missing.external.launcher").commit()
        val fixture = Robolectric.buildActivity(AdminActivity::class.java).create().start().resume()
        val activity = fixture.get()
        try {
            val controller = MainProfileLaunchController(activity, prefs, ProfilePrefsManager(context))
            assertTrue(controller.launchProfile(ProfilePrefsManager.PROFILE_PAPA))

            val jobField = MainProfileLaunchController::class.java.getDeclaredField("launchJob").apply { isAccessible = true }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (System.nanoTime() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val job = jobField.get(controller) as Job?
                if (job != null && job.isCompleted) break
                Thread.yield()
            }

            assertEquals(context.packageName, prefs.getString(Prefs.Key.PKG_PAPA, null))
            val started = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull(started)
            assertEquals(HomeActivity::class.java.name, started.component?.className)
        } finally {
            fixture.pause().stop().destroy()
        }
    }

    @Test
    fun adminActivityRespectsOffMotionAndPausesAmbientBackgroundInOnPause() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val desiredField = AnimatedGradientView::class.java.getDeclaredField("animadorDeseado").apply { isAccessible = true }

        prefs.edit().clear().putString(Prefs.Key.MOTION_MODE, "off").commit()
        val offFixture = Robolectric.buildActivity(AdminActivity::class.java).create().start().resume()
        try {
            val bg = offFixture.get().findViewById<AnimatedGradientView>(R.id.animatedBackground)
            assertFalse("MOTION_MODE=off must keep AdminActivity ambient animator paused", desiredField.getBoolean(bg))
        } finally {
            offFixture.pause().stop().destroy()
        }

        prefs.edit().clear().putString(Prefs.Key.MOTION_MODE, "high").commit()
        val highFixture = Robolectric.buildActivity(AdminActivity::class.java).create().start().resume()
        try {
            val bg = highFixture.get().findViewById<AnimatedGradientView>(R.id.animatedBackground)
            assertTrue(desiredField.getBoolean(bg))
            highFixture.pause()
            assertFalse("onPause must pause AdminActivity ambient animator", desiredField.getBoolean(bg))
        } finally {
            highFixture.stop().destroy()
        }
    }

    @Test
    fun settingsUserControllerKeepsFallbackIconWhenProfilePhotoIsMissing() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().clear()
            .putString(Prefs.Key.PERFIL_ACTIVO, ProfilePrefsManager.PROFILE_PAPA)
            .putString(Prefs.Key.FOTO_PAPA, "/nonexistent/deleted_avatar.jpg")
            .putBoolean(Prefs.Key.FOTO_RUBEN, false)
            .putInt(Prefs.Key.NOMBRE_PAPA, 123)
            .commit()

        val fixture = Robolectric.buildActivity(AdminActivity::class.java).create().start().resume().visible()
        val activity = fixture.get()
        try {
            val binding = TabUserProfileBinding.inflate(LayoutInflater.from(activity))
            activity.setContentView(binding.root)
            val profilePrefs = ProfilePrefsManager(activity)
            val imageController = SettingsImageController(
                activity,
                profilePrefs,
                activity.lifecycleScope,
                Dispatchers.Main.immediate,
                { activity.isDestroyed },
                {},
                artworkDispatcher = Dispatchers.Main.immediate
            )
            val guard = DrivingActionGuard(activity)
            val controller = SettingsUserController(
                activity,
                prefs,
                profilePrefs,
                imageController::loadImageAsync,
                { it },
                activity.lifecycleScope,
                activity,
                guard
            ) {}

            controller.bind(binding)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(activity.getString(R.string.nombre_papa_default).uppercase(), binding.txtUserProfileName.text.toString())
            assertNotNull("Fallback drawable must remain visible when file is missing", binding.imgUserPhoto.drawable)
            assertEquals(ColorStateList.valueOf(Color.WHITE), binding.imgUserPhoto.imageTintList)
            assertEquals(28, binding.imgUserPhoto.paddingLeft)
            profilePrefs.putString(Prefs.Key.UI_THEME, "Light")
            controller.refreshTheme()
            assertEquals(
                SettingsPalettePolicy.forTheme("Light")!!.textSecondary,
                binding.imgUserPhoto.imageTintList!!.defaultColor
            )

            // Active profile malformed photo type + blank name on RUBEN must fall back cleanly.
            prefs.edit()
                .putString(Prefs.Key.PERFIL_ACTIVO, ProfilePrefsManager.PROFILE_RUBEN)
                .putString(Prefs.Key.NOMBRE_RUBEN, "   ")
                .commit()
            controller.bind(binding)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(activity.getString(R.string.nombre_ruben_default).uppercase(), binding.txtUserProfileName.text.toString())
            assertNotNull(binding.imgUserPhoto.drawable)
            guard.close()
        } finally {
            fixture.pause().stop().destroy()
        }
    }

    @Test
    fun settingsResetControllerInvalidatesWallpaperCacheOnMainThread() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val genField = LauncherBackgrounds::class.java.getDeclaredField("cacheGeneration").apply { isAccessible = true }
        val beforeGen = genField.getLong(LauncherBackgrounds)

        val fixture = Robolectric.buildActivity(AdminActivity::class.java).create().start().resume()
        val activity = fixture.get()
        var succeeded = false
        try {
            val controller = SettingsResetController(
                activity,
                ProfilePrefsManager(activity),
                onSuccess = { succeeded = true },
                onFailure = {}
            )
            prefs.edit().putString(Prefs.Key.UI_THEME, "red").commit()
            controller.reset()

            val jobField = SettingsResetController::class.java.getDeclaredField("resetJob").apply { isAccessible = true }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (System.nanoTime() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val job = jobField.get(controller) as Job?
                if (job != null && job.isCompleted) break
                Thread.yield()
            }

            assertTrue(succeeded)
            assertTrue("Reset must invalidate LauncherBackgrounds cache on Main", genField.getLong(LauncherBackgrounds) > beforeGen)
        } finally {
            fixture.pause().stop().destroy()
        }
    }
}
