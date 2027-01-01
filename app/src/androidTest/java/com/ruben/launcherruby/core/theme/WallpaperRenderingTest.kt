package com.ruben.launcherruby.core.theme

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.StrictMode
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.music.HomePaletteExtractor
import com.ruben.launcherruby.ui.home.music.HomeArtworkPaletteController
import com.ruben.launcherruby.ui.home.theme.AndroidHomeThemeMotionPort
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class WallpaperRenderingTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private class QueuedMain : CoroutineDispatcher() {
        val tasks = LinkedBlockingQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private inner class Fixture : AutoCloseable {
        val target = instrumentation.targetContext
        val prefix = "wallpaper_render_${UUID.randomUUID()}_"
        val directory = File(target.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = target.getSharedPreferences(prefix + name, mode)
        }
        val prefs = ProfilePrefsManager(context)
        val main = QueuedMain()
        val scope = CoroutineScope(SupervisorJob() + main)
        lateinit var view: ImageView
        init {
            instrumentation.runOnMainSync {
                view = ImageView(target)
                LauncherBackgrounds.invalidateWallpaperCache()
            }
        }
        fun image(name: String, color: Int): String {
            val file = File(directory, name)
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { bitmap.recycle() }
            return file.path
        }
        fun render() = LauncherBackgrounds.renderWallpaper(scope, view, prefs) { true }
        fun awaitBitmap(color: Int? = null): Bitmap {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline) {
                var bitmap: Bitmap? = null
                instrumentation.runOnMainSync {
                    main.drain()
                    bitmap = (view.drawable as? BitmapDrawable)?.bitmap
                }
                bitmap?.takeIf { color == null || it.getPixel(0, 0) == color }?.let { return it }
                Thread.sleep(10)
            }
            error("Wallpaper was not rendered")
        }
        fun awaitIdle() {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline) {
                instrumentation.runOnMainSync { main.drain() }
                if (scope.coroutineContext[Job]!!.children.none()) return
                Thread.sleep(10)
            }
            error("Wallpaper request did not finish")
        }
        override fun close() {
            instrumentation.runOnMainSync { scope.cancel(); main.drain(); LauncherBackgrounds.invalidateWallpaperCache() }
            directory.deleteRecursively()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben").forEach {
                target.deleteSharedPreferences(prefix + it)
            }
        }
    }

    @Test fun trimmingDuringLoadStillDisplaysTheWallpaperWithoutRefillingTheCache() {
        Fixture().use { f ->
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH, f.image("trim.png", Color.RED))
            instrumentation.runOnMainSync {
                f.render()
                LauncherBackgrounds.trimCache()
            }
            val displayed = f.awaitBitmap(Color.RED)
            instrumentation.runOnMainSync {
                assertFalse(displayed.isRecycled)
                assertFalse(LauncherBackgrounds.renderCachedWallpaper(ImageView(f.target), f.prefs))
                f.render()
            }
            f.awaitIdle()
            instrumentation.runOnMainSync {
                assertTrue(LauncherBackgrounds.renderCachedWallpaper(ImageView(f.target), f.prefs))
            }
        }
    }

    @Test fun corruptPreparedCopyFallsBackToTheOriginal() {
        Fixture().use { f ->
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH, f.image("original.png", Color.RED))
            f.prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH,
                File(f.directory, "corrupt.jpg").apply { writeText("broken") }.path)
            instrumentation.runOnMainSync { f.render() }
            assertEquals(Color.RED, f.awaitBitmap().getPixel(0, 0))
        }
    }

    @Test fun preparedCopyIsActiveWhenTheOriginalIsMissing() {
        Fixture().use { f ->
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH, File(f.directory, "missing.jpg").path)
            f.prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, f.image("prepared.png", Color.BLUE))
            instrumentation.runOnMainSync {
                assertTrue(LauncherBackgrounds.isWallpaperActive(f.prefs))
                f.render()
            }
            assertEquals(Color.BLUE, f.awaitBitmap().getPixel(0, 0))
        }
    }

    @Test fun identicalPendingRequestsShareOneWallpaperLoad() {
        Fixture().use { f ->
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH, f.image("original.png", Color.RED))
            instrumentation.runOnMainSync {
                repeat(20) { f.render() }
                assertEquals(1, f.scope.coroutineContext[Job]!!.children.count())
            }
            assertEquals(Color.RED, f.awaitBitmap().getPixel(0, 0))
        }
    }

    @Test fun replacingDashboardDiscardsBothLateWallpaperAndLateFallback() {
        for (valid in listOf(true, false)) Fixture().use { f ->
            val path = if (valid) f.image("original.png", Color.RED) else File(f.directory, "missing.png").path
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH, path)
            val retired = f.view
            val views = HomeViews().apply { backgroundGradient = retired }
            var oldFallbacks = 0
            lateinit var pending: Job
            val artworkOccupied = CountDownLatch(1)
            val releaseArtwork = CountDownLatch(1)
            f.scope.launch(DispatcherProvider.artwork) {
                artworkOccupied.countDown()
                releaseArtwork.await()
            }
            try {
                assertTrue(artworkOccupied.await(5, TimeUnit.SECONDS))
                instrumentation.runOnMainSync {
                    val previousChildren = f.scope.coroutineContext[Job]!!.children.toSet()
                    LauncherBackgrounds.renderWallpaper(f.scope, retired, f.prefs, { oldFallbacks++ }) { true }
                    pending = f.scope.coroutineContext[Job]!!.children.single { it !in previousChildren }
                    f.main.tasks.remove().run()
                }
            } finally {
                releaseArtwork.countDown()
            }
            val publication = checkNotNull(f.main.tasks.poll(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                views.clearDashboardViews()
                assertTrue(pending.isCancelled)
                assertNull(retired.getTag(R.id.wallpaper_request))
                publication.run()
                f.view = ImageView(f.target)
                views.backgroundGradient = f.view
                f.render()
            }
            f.awaitIdle()
            instrumentation.runOnMainSync {
                assertNull(retired.drawable)
                assertEquals(0, oldFallbacks)
                if (valid) assertEquals(Color.RED, (f.view.drawable as BitmapDrawable).bitmap.getPixel(0, 0))
                else assertTrue(f.view.drawable is GradientDrawable)
                assertNull(f.view.getTag(R.id.wallpaper_request))
            }
        }
    }

    @Test fun cachedBackgroundNeedsNoMainDiskReadsAndStillDetectsFileReplacement() {
        Fixture().use { f ->
            val path = f.image("original.png", Color.RED)
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH, path)
            instrumentation.runOnMainSync { f.render() }
            f.awaitBitmap(Color.RED)
            val oldTimestamp = File(path).lastModified()
            f.image("original.png", Color.BLUE)
            assertTrue(File(path).setLastModified(oldTimestamp + 2_000L))
            instrumentation.runOnMainSync {
                val violations = mutableListOf<String>()
                val policy = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads()
                    .penaltyListener({ it.run() }) { violations.add(it.toString()) }.build())
                try {
                    assertNotNull(LauncherBackgrounds.wallpaperKey(f.prefs))
                    assertTrue(LauncherBackgrounds.isWallpaperActive(f.prefs))
                    assertTrue(LauncherBackgrounds.renderCachedWallpaper(f.view, f.prefs))
                    f.render()
                    f.main.drain()
                } finally { StrictMode.setThreadPolicy(policy) }
                assertTrue("Main performed disk reads: $violations", violations.isEmpty())
            }
            f.awaitBitmap(Color.BLUE)
        }
    }

    @Test fun invalidImagesRestoreTheThemeAndRetireTheActiveWallpaperState() {
        Fixture().use { f ->
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH,
                File(f.directory, "broken-original.jpg").apply { writeText("broken") }.path)
            f.prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, File(f.directory, "missing.jpg").path)
            for (theme in listOf("Light", "Dark")) {
                f.prefs.putString(Prefs.Key.UI_THEME, theme)
                instrumentation.runOnMainSync { f.render() }
                f.awaitIdle()
                instrumentation.runOnMainSync {
                    assertFalse(LauncherBackgrounds.isWallpaperActive(f.prefs))
                    assertTrue(f.view.drawable is GradientDrawable)
                    assertNull(f.view.colorFilter)
                }
            }
        }
    }
    @Test fun lateWallpaperFallbackReappliesTheCurrentMusicPaletteOnWarmResume() {
        Fixture().use { f ->
            f.prefs.putString(Prefs.Key.WALLPAPER_PATH, File(f.directory, "broken.jpg").apply { writeText("broken") }.path)
            lateinit var port: AndroidHomeThemeMotionPort
            lateinit var palette: HomeArtworkPaletteController
            instrumentation.runOnMainSync {
                val views = HomeViews().apply { backgroundGradient = f.view }
                val result = HomePaletteExtractor.Result(
                    Color.CYAN, Color.BLUE, Color.RED, Color.BLUE, Color.CYAN)
                palette = HomeArtworkPaletteController(views,
                    animatedBackgroundMode = { Prefs.BG_MODE_MUSIC }, globalDynamicBackground = { true },
                    wallpaperActive = { LauncherBackgrounds.isWallpaperActive(f.prefs) },
                    isActivityDestroyed = { false }, onApplyTheme = {}, onApplyCanvasMode = {},
                    onApplyProgressColor = {}, onSyncLeds = {}, accentColor = { Color.GREEN },
                    onArtworkThemeColorsChanged = { _, _ -> }, decorativeEffectsAllowed = { false }, reapplyBackdrop = {})
                port = AndroidHomeThemeMotionPort(f.scope, views, f.prefs,
                    accentViews = { emptyList() }, classicDashboard = { null }, applyProgressColor = {},
                    notifyMapThemeChanged = {}, isHostAlive = { true }, clearDynamicPaletteAction = {},
                    reevaluateBackdropAction = {}, phoneMotionAction = {}, manageRadioWaveAction = {},
                    hideRadioWaveAction = {}, mapDecorativeMotionAction = {},
                    reapplyMusicPaletteAction = { palette.apply(result, true) })
                assertTrue(port.renderTheme("Dark", HomeThemeApplyReason.REGULAR, true, false))
            }
            f.awaitIdle()
            instrumentation.runOnMainSync {
                assertNotNull(f.view.colorFilter)
                assertFalse(port.renderTheme("Dark", HomeThemeApplyReason.REGULAR, true, true))
                palette.apply(HomePaletteExtractor.Result(
                    Color.CYAN, Color.BLUE, Color.RED, Color.BLUE, Color.CYAN), true)
                assertNotNull(f.view.colorFilter)
            }
            f.awaitIdle()
            instrumentation.runOnMainSync {
                assertFalse(LauncherBackgrounds.isWallpaperActive(f.prefs))
                assertNotNull("Late fallback removed the music tint", f.view.colorFilter)
            }
        }
    }

}
