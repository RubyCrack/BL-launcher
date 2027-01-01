package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(AndroidJUnit4::class)
class SettingsWallpaperSelectionTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private class QueuedIo : CoroutineDispatcher() {
        val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    private inner class Fixture : AutoCloseable {
        val target = instrumentation.targetContext
        val prefix = "wallpaper-${UUID.randomUUID()}-"
        val directory = File(target.cacheDir, prefix).apply { mkdirs() }
        var failProfileWrites = false
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val stored = target.getSharedPreferences(prefix + name, mode)
                if (!failProfileWrites || !name.endsWith("_profile_papa")) return stored
                return object : SharedPreferences by stored {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = stored.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun commit(): Boolean {
                                assertNotEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                                editor.commit()
                                return false
                            }
                        }
                    }
                }
            }
        }
        val prefs = ProfilePrefsManager(context)
        val io = QueuedIo()
        val callbacks = AtomicInteger()
        val systemWrites = AtomicInteger()
        lateinit var registry: LifecycleRegistry
        val owner = object : LifecycleOwner {
            override val lifecycle: Lifecycle get() = registry
        }
        lateinit var controller: SettingsImageController
        init {
            onMain {
                registry = LifecycleRegistry(owner).apply { currentState = Lifecycle.State.RESUMED }
                prefs.setActiveProfile("PAPA")
                controller = SettingsImageController(context, prefs, owner.lifecycleScope, io,
                    { false }, { callbacks.incrementAndGet() }, { systemWrites.incrementAndGet() })
            }
        }
        fun image(name: String, color: Int): Uri {
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            val file = File(directory, name)
            try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { bitmap.recycle() }
            return Uri.fromFile(file)
        }
        fun awaitPreparedImport(): List<File> {
            // Run the reservation, then leave publication queued while both files are in flight.
            await(drain = false) { io.tasks.isNotEmpty() }
            io.tasks.remove().run()
            await(drain = false) { io.tasks.isNotEmpty() }
            val files = directory.listFiles()!!.filter { it.name.startsWith("papa_wallpaper_custom_") }
            assertEquals(2, files.size)
            assertTrue(files.all { it.isFile && it.length() > 0 })
            assertNull(prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertNull(prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            return files
        }
        fun await(drain: Boolean = true, condition: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline) {
                if (drain) io.drain()
                instrumentation.waitForIdleSync()
                if (condition()) return
                Thread.sleep(10)
            }
            fail("Wallpaper operation did not finish")
        }
        override fun close() {
            onMain { registry.currentState = Lifecycle.State.DESTROYED }
            io.drain()
            instrumentation.waitForIdleSync()
            io.drain()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben").forEach {
                target.deleteSharedPreferences(prefix + it)
            }
            directory.deleteRecursively()
        }
    }

    @Test fun defaultChoiceCancelsPendingImportAndClearsBothPaths() {
        Fixture().use { f ->
            val image = f.image("pending.png", Color.RED)
            onMain {
                f.prefs.putString(Prefs.Key.WALLPAPER_PATH, "previous")
                f.prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, "previous-prepared")
                f.controller.processSelectedWallpaper(image, "papa_wallpaper_custom.jpg")
            }
            f.await(drain = false) { f.io.tasks.isNotEmpty() }
            onMain { f.controller.restoreDefaultWallpaper() }
            f.await { f.callbacks.get() == 1 && f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            assertFalse(com.ruben.launcherruby.core.theme.LauncherBackgrounds.isWallpaperActive(f.prefs))
            assertEquals(0, f.systemWrites.get())
        }
    }

    @Test fun resetDuringImportPreventsPublicationAndPreservesInFlightFiles() {
        Fixture().use { f ->
            val source = f.image("pending.png", Color.RED)
            onMain { f.controller.processSelectedWallpaper(source, "papa_wallpaper_custom.jpg") }
            val pending = f.awaitPreparedImport()
            assertTrue(f.prefs.clearAllSettings())
            assertTrue(pending.all(File::isFile))
            f.await { f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            assertTrue(pending.none(File::exists))
            assertEquals(0, f.callbacks.get())
            assertEquals(0, f.systemWrites.get())
        }
    }

    @Test fun defaultChoiceSuppressesLegacyFallbackAndKeepsOtherProfile() {
        Fixture().use { f ->
            f.context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
                .putString(Prefs.Key.WALLPAPER_PATH, "legacy")
                .putString(Prefs.Key.WALLPAPER_PREPARED_PATH, "legacy-prepared").commit()
            onMain {
                f.prefs.setActiveProfile("RUBEN")
                f.prefs.putString(Prefs.Key.WALLPAPER_PATH, "ruben")
                f.prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, "ruben-prepared")
                f.prefs.setActiveProfile("PAPA")
                f.controller.restoreDefaultWallpaper()
            }
            f.await { f.callbacks.get() == 1 }
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            onMain { f.prefs.setActiveProfile("RUBEN") }
            assertEquals("ruben", f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertEquals("ruben-prepared", f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
        }
    }

    @Test fun defaultChoiceDeletesOnlyWallpaperFilesNotReferencedByAnotherProfile() {
        Fixture().use { f ->
            val shared = File(f.directory, "papa_wallpaper_custom_${UUID.randomUUID()}.jpg").apply { writeText("shared") }
            val prepared = File(f.directory, "papa_wallpaper_custom_${UUID.randomUUID()}_fb.jpg").apply { writeText("prepared") }
            f.context.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE).edit()
                .putString(Prefs.Key.WALLPAPER_PATH, shared.path).commit()
            onMain {
                f.prefs.putString(Prefs.Key.WALLPAPER_PATH, shared.path)
                f.prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, prepared.path)
                f.controller.restoreDefaultWallpaper()
            }
            f.await { f.callbacks.get() == 1 }
            assertTrue(shared.isFile)
            assertFalse(prepared.exists())
        }
    }

    @Test fun failedDefaultChoicePreservesSavedWallpaper() {
        Fixture().use { f ->
            val saved = File(f.directory, "papa_wallpaper_custom_${UUID.randomUUID()}.jpg").apply { writeText("saved") }
            val prepared = File(f.directory, "papa_wallpaper_custom_${UUID.randomUUID()}_fb.jpg").apply { writeText("prepared") }
            onMain {
                f.prefs.putString(Prefs.Key.WALLPAPER_PATH, saved.path)
                f.prefs.putString(Prefs.Key.WALLPAPER_PREPARED_PATH, prepared.path)
            }
            f.failProfileWrites = true
            onMain { f.controller.restoreDefaultWallpaper() }
            f.await { f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            assertEquals(saved.path, f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertEquals(prepared.path, f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            assertTrue(saved.isFile && prepared.isFile)
            assertEquals(0, f.callbacks.get())
        }
    }

    @Test fun latestSelectionWinsAndCancelledFilesAreRemoved() {
        Fixture().use { f ->
            val red = f.image("red.png", Color.RED)
            val blue = f.image("blue.png", Color.BLUE)
            onMain { f.controller.processSelectedWallpaper(red, "papa_wallpaper_custom.jpg") }
            val cancelled = f.awaitPreparedImport()
            onMain { f.controller.processSelectedWallpaper(blue, "papa_wallpaper_custom.jpg") }
            f.await { f.callbacks.get() == 1 }
            f.await { f.directory.listFiles()!!.count { it.name.startsWith("papa_wallpaper_custom_") } == 2 }
            assertTrue(cancelled.none(File::exists))
            val original = f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH)!!
            val prepared = f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH)!!
            assertTrue(File(prepared).isFile)
            val bitmap = BitmapFactory.decodeFile(original)
            try { assertEquals(Color.BLUE, bitmap.getPixel(0, 0)) } finally { bitmap.recycle() }
            assertEquals(1, f.systemWrites.get())
        }
    }

    @Test fun profileSwitchDuringPreparationCannotWriteTheOtherProfile() {
        Fixture().use { f ->
            val source = f.image("red.png", Color.RED)
            onMain { f.controller.processSelectedWallpaper(source, "papa_wallpaper_custom.jpg") }
            f.await(drain = false) { f.io.tasks.isNotEmpty() }
            onMain { ProfilePrefsManager(f.context).setActiveProfile("RUBEN") }
            val papa = f.context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
            f.await { papa.contains(Prefs.Key.WALLPAPER_PREPARED_PATH) }
            assertNotNull(papa.getString(Prefs.Key.WALLPAPER_PATH, null))
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertEquals(0, f.callbacks.get())
            assertEquals(0, f.systemWrites.get())
        }
    }

    @Test fun profileSwitchAfterPersistenceCannotApplyTheOldWallpaperOrRefreshTheNewProfile() {
        Fixture().use { f ->
            val source = f.image("red.png", Color.RED)
            onMain { f.controller.processSelectedWallpaper(source, "papa_wallpaper_custom.jpg") }
            f.awaitPreparedImport()
            f.io.tasks.remove().run()
            f.await(drain = false) { f.io.tasks.isNotEmpty() }
            val papa = f.context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
            assertTrue(File(papa.getString(Prefs.Key.WALLPAPER_PATH, null)!!).isFile)
            assertTrue(File(papa.getString(Prefs.Key.WALLPAPER_PREPARED_PATH, null)!!).isFile)
            onMain { f.prefs.setActiveProfile("RUBEN") }
            f.await { f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            assertEquals(0, f.systemWrites.get())
            assertEquals(0, f.callbacks.get())
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertNull(f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
        }
    }

    @Test fun profileSwitchDuringSystemApplicationCannotRefreshTheNewProfile() {
        Fixture().use { f ->
            val source = f.image("red.png", Color.RED)
            onMain {
                f.controller = SettingsImageController(f.context, f.prefs, f.owner.lifecycleScope, f.io,
                    { false }, { f.callbacks.incrementAndGet() }, {
                        f.systemWrites.incrementAndGet()
                        f.prefs.setActiveProfile("RUBEN")
                    })
                f.controller.processSelectedWallpaper(source, "papa_wallpaper_custom.jpg")
            }
            f.await { f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            assertEquals(1, f.systemWrites.get())
            assertEquals(0, f.callbacks.get())
            assertEquals("RUBEN", f.prefs.activeProfile)
        }
    }
    @Test fun invalidReplacementKeepsBothLastGoodPathsAndDoesNotTouchTheSystemWallpaper() {
        Fixture().use { f ->
            onMain { f.controller.processSelectedWallpaper(f.image("good.png", Color.RED), "papa_wallpaper_custom.jpg") }
            f.await { f.callbacks.get() == 1 && f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            val original = f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH)
            val prepared = f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH)
            val corrupt = File(f.directory, "broken.jpg").apply { writeText("broken") }
            onMain { f.controller.processSelectedWallpaper(Uri.fromFile(corrupt), "papa_wallpaper_custom.jpg") }
            f.await { f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            assertEquals(original, f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertEquals(prepared, f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            assertTrue(File(original!!).isFile)
            assertTrue(File(prepared!!).isFile)
            assertEquals(1, f.callbacks.get())
            assertEquals(1, f.systemWrites.get())
            assertEquals(2, f.directory.listFiles()!!.count { it.name.startsWith("papa_wallpaper_custom_") })
        }
    }

    @Test fun failedPreferenceWriteKeepsThePreviousWallpaperAndSkipsSystemPublication() {
        Fixture().use { f ->
            val first = f.image("first.png", Color.RED)
            val second = f.image("second.png", Color.BLUE)
            onMain { f.controller.processSelectedWallpaper(first, "papa_wallpaper_custom.jpg") }
            f.await { f.callbacks.get() == 1 && f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            val original = f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH)
            val prepared = f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH)
            f.failProfileWrites = true
            onMain { f.controller.processSelectedWallpaper(second, "papa_wallpaper_custom.jpg") }
            f.await { f.owner.lifecycleScope.coroutineContext[Job]!!.children.none() }
            assertEquals(original, f.prefs.getNullableString(Prefs.Key.WALLPAPER_PATH))
            assertEquals(prepared, f.prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH))
            assertTrue(File(original!!).isFile)
            assertTrue(File(prepared!!).isFile)
            assertEquals(1, f.callbacks.get())
            assertEquals(1, f.systemWrites.get())
        }
    }

}
