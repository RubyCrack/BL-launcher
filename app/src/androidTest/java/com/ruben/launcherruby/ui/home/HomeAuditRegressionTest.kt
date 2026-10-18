package com.ruben.launcherruby.ui.home

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.os.SystemClock
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.ui.main.profile.MainProfilePhotoController
import com.ruben.launcherruby.ui.main.profile.ProfilePhotoSlot
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class HomeAuditRegressionTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val target get() = instrumentation.targetContext

    @Test fun invalidGpsMustNotBecomeAFreshStoppedVehicle() {
        val healthField = LauncherEventBus.javaClass.getDeclaredField("_health").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val health = healthField.get(null) as MutableStateFlow<LauncherEventBus.HealthState>
        val fields = listOf("vehicle", "gps").map { name ->
            DrivingActionSignals.javaClass.getDeclaredField(name).apply { isAccessible = true }
        }
        val previousHealth = health.value
        val previousSignals = fields.map { it.get(null) }
        try {
            health.value = LauncherEventBus.HealthState()
            fields.forEach { it.set(null, null) }
            val gps = Location("audit").apply {
                latitude = 40.0; longitude = -3.0
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                speed = Float.NaN
            }
            for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f)) {
                health.value = LauncherEventBus.HealthState()
                fields.forEach { it.set(null, null) }
                gps.speed = invalid
                assertTrue(gps.hasSpeed())
                LauncherEventBus.updateGps(gps)
                assertEquals(DrivingState.UNKNOWN, DrivingActionSignals.currentState())
                assertEquals(-1, LauncherEventBus.health.value.lastGpsSpeedKmh)
            }
            gps.speed = 0f
            health.value = LauncherEventBus.HealthState()
            LauncherEventBus.updateGps(gps)
            assertEquals(DrivingState.STOPPED, DrivingActionSignals.currentState())
        } finally {
            health.value = previousHealth
            fields.zip(previousSignals).forEach { (field, value) -> field.set(null, value) }
        }
    }

    @Test fun anotherManagerMustNotKeepReadingAndWritingThePreviousProfile() {
        val prefix = "audit-${UUID.randomUUID()}-"
        val stores = mutableListOf<SharedPreferences>()
        val isolated = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                target.getSharedPreferences(prefix + name, mode).also { stores.add(it) }
        }
        try {
            val writer = ProfilePrefsManager(isolated)
            writer.setActiveProfile("PAPA")
            writer.putString(Prefs.Key.UI_THEME, "Dark")
            writer.setActiveProfile("RUBEN")
            writer.putString(Prefs.Key.UI_THEME, "Light")
            writer.setActiveProfile("PAPA")
            val reader = ProfilePrefsManager(isolated)
            writer.setActiveProfile("RUBEN")
            assertEquals("Light", reader.getString(Prefs.Key.UI_THEME, "unset"))
            reader.putString(Prefs.Key.UI_THEME, "Updated")
            assertEquals("Updated", writer.getString(Prefs.Key.UI_THEME, "unset"))
            reader.putBoolean(Prefs.Key.NEON_GLOW_ON, true)
            assertTrue(writer.getBoolean(Prefs.Key.NEON_GLOW_ON, false))
            writer.setActiveProfile("PAPA")
            assertEquals("Dark", reader.getString(Prefs.Key.UI_THEME, "unset"))
            assertNotNull(reader.replaceProfileStringsSync("RUBEN", mapOf(
                Prefs.Key.WALLPAPER_PATH to "original",
                Prefs.Key.WALLPAPER_PREPARED_PATH to "prepared"
            )))
            assertNull(reader.getNullableString(Prefs.Key.WALLPAPER_PATH))
            writer.setActiveProfile("RUBEN")
            assertEquals("original", reader.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertEquals("prepared", reader.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            reader.putInt(Prefs.Key.MUSIC_CANVAS_INTENSITY, 37)
            assertEquals(37, writer.getInt(Prefs.Key.MUSIC_CANVAS_INTENSITY, -1))
            reader.putLong(Prefs.Key.AUTO_LAUNCH_BOOT_ID, 123L)
            assertEquals(123L, writer.getLong(Prefs.Key.AUTO_LAUNCH_BOOT_ID, -1L))
            reader.putCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, 40.123456)
            assertEquals(40.123456, writer.getCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, 0f), 0.000001)
            reader.remove(Prefs.Key.WALLPAPER_PATH)
            assertNull(writer.getNullableString(Prefs.Key.WALLPAPER_PATH))
        } finally { stores.distinct().forEach { it.edit().clear().commit() } }
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    @Test fun reselectingACachedPhotoMustInvalidateAnOlderPendingDecode() {
        val directory = File(target.cacheDir, "audit-${UUID.randomUUID()}").apply { mkdirs() }
        fun image(name: String, color: Int): String {
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            val file = File(directory, name)
            try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { bitmap.recycle() }
            return file.absolutePath
        }
        val red = image("red.png", Color.RED)
        val blue = image("blue.png", Color.BLUE)
        val dispatcher = QueuedDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val controller = MainProfilePhotoController(scope)
        lateinit var view: ImageView
        fun awaitColor(expected: Int) {
            repeat(200) {
                var ready = false
                instrumentation.runOnMainSync {
                    dispatcher.drain()
                    ready = (view.drawable as? BitmapDrawable)?.bitmap?.getPixel(0, 0) == expected
                }
                if (ready) return
                Thread.sleep(10)
            }
            fail("Photo did not become color $expected")
        }
        try {
            instrumentation.runOnMainSync {
                view = ImageView(target)
                controller.show(ProfilePhotoSlot.PAPA, red, 8, view, R.drawable.ic_sidebar_user) { true }
            }
            awaitColor(Color.RED)
            instrumentation.runOnMainSync {
                controller.show(ProfilePhotoSlot.PAPA, blue, 8, view, R.drawable.ic_sidebar_user) { true }
                controller.show(ProfilePhotoSlot.PAPA, red, 8, view, R.drawable.ic_sidebar_user) { true }
                dispatcher.drain()
            }
            // Wait until all queued delivery has had time to arrive, then inspect the selected photo.
            repeat(50) {
                Thread.sleep(10)
                instrumentation.runOnMainSync { dispatcher.drain() }
            }
            instrumentation.runOnMainSync {
                assertEquals("An old blue decode replaced the reselected cached red photo", Color.RED,
                    (view.drawable as BitmapDrawable).bitmap.getPixel(0, 0))
            }
        } finally {
            instrumentation.runOnMainSync { scope.cancel(); controller.release() }
            directory.deleteRecursively()
        }
    }
}
