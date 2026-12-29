package com.ruben.launcherruby.core.theme

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.widget.ImageView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class LauncherBackgroundsTest {

    @Test
    fun renderDefaultResetsScaleTypeAfterCustomWallpaperAndClearsRequestTag() {
        val app = RuntimeEnvironment.getApplication()
        val prefix = "lb-test-${UUID.randomUUID()}-"
        val dir = File(app.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences(prefix + name, mode)
        }
        val prefs = ProfilePrefsManager(context)
        val view = ImageView(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        LauncherBackgrounds.invalidateWallpaperCache()
        try {
            val imgFile = File(dir, "wall.png")
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            try { imgFile.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { bmp.recycle() }

            prefs.putString(Prefs.Key.WALLPAPER_PATH, imgFile.path)
            LauncherBackgrounds.renderWallpaper(scope, view, prefs) { true }

            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline && view.drawable !is BitmapDrawable) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue(view.drawable is BitmapDrawable)
            assertEquals(ImageView.ScaleType.CENTER_CROP, view.scaleType)
            assertNull(view.getTag(R.id.wallpaper_request))

            prefs.putString(Prefs.Key.WALLPAPER_PATH, "")
            LauncherBackgrounds.renderWallpaper(scope, view, prefs) { true }
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue(view.drawable is GradientDrawable)
            assertEquals(ImageView.ScaleType.FIT_XY, view.scaleType)
            assertNull(view.getTag(R.id.wallpaper_request))
        } finally {
            scope.cancel()
            LauncherBackgrounds.invalidateWallpaperCache()
            dir.deleteRecursively()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben").forEach {
                app.deleteSharedPreferences(prefix + it)
            }
        }
    }

    @Test
    fun trimCacheDropsStaticCacheWithoutRecyclingDisplayedBitmapOrChangingKey() {
        val app = RuntimeEnvironment.getApplication()
        val prefix = "lb-trim-${UUID.randomUUID()}-"
        val dir = File(app.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences(prefix + name, mode)
        }
        val prefs = ProfilePrefsManager(context)
        val view = ImageView(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        LauncherBackgrounds.invalidateWallpaperCache()
        try {
            val imgFile = File(dir, "wall.png")
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
            try { imgFile.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { bmp.recycle() }

            prefs.putString(Prefs.Key.WALLPAPER_PATH, imgFile.path)
            LauncherBackgrounds.renderWallpaper(scope, view, prefs) { true }
            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline && view.drawable !is BitmapDrawable) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            val displayedBitmap = (view.drawable as BitmapDrawable).bitmap
            val keyBefore = LauncherBackgrounds.wallpaperKey(prefs)

            LauncherBackgrounds.trimCache()

            assertEquals(keyBefore, LauncherBackgrounds.wallpaperKey(prefs))
            assertTrue("Live displayed bitmap must stay unrecycled", !displayedBitmap.isRecycled)
            assertTrue("Cached render must return false after trimCache", !LauncherBackgrounds.renderCachedWallpaper(ImageView(app), prefs))
        } finally {
            scope.cancel()
            LauncherBackgrounds.invalidateWallpaperCache()
            dir.deleteRecursively()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben").forEach {
                app.deleteSharedPreferences(prefix + it)
            }
        }
    }
}
