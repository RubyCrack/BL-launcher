package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SettingsResetWallpaperRuntimeTest {
    private class QueuedIo : CoroutineDispatcher() {
        val tasks = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun drain() { while (true) (tasks.poll() ?: return).run() }
    }

    @Test fun failedPreparationReportsPartialResetButCancellationStopsReset() {
        val application = RuntimeEnvironment.getApplication()
        val prefix = "reset-preparation-${UUID.randomUUID()}-"
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = application.getSharedPreferences(prefix + name, mode)
        }
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED
        val prefs = ProfilePrefsManager(context)
        val jobField = SettingsResetController::class.java.getDeclaredField("resetJob").apply { isAccessible = true }
        try {
            for (cancelled in listOf(false, true)) {
                val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
                assertTrue(global.edit().putString("reset-test", "present").commit())
                var partial = false
                val reset = SettingsResetController(owner, prefs,
                    onSuccess = { fail("Incomplete reset reported success") },
                    onFailure = { fail("Unexpected storage failure") },
                    onPartialFailure = { partial = true },
                    beforeReset = { if (cancelled) throw CancellationException() else error("disconnect failed") })
                reset.reset()
                val deadline = System.nanoTime() + 5_000_000_000L
                while (System.nanoTime() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    if ((jobField.get(reset) as Job?)?.isCompleted == true) break
                    Thread.yield()
                }
                assertTrue((jobField.get(reset) as Job).isCompleted)
                assertEquals(!cancelled, partial)
                assertEquals(cancelled, global.contains("reset-test"))
            }
        } finally {
            owner.registry.currentState = Lifecycle.State.DESTROYED
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben").forEach {
                application.deleteSharedPreferences(prefix + it)
            }
        }
    }

    @Test fun resetWaitsForPendingImportCleanupAndCannotBeRepopulated() {
        val application = RuntimeEnvironment.getApplication()
        val prefix = "reset-wallpaper-${UUID.randomUUID()}-"
        val directory = File(application.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int) = application.getSharedPreferences(prefix + name, mode)
        }
        val prefs = ProfilePrefsManager(context)
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED
        val io = QueuedIo()
        var imported = 0
        var resetSucceeded = false
        var cancellationStarted = false
        val controller = SettingsImageController(context, prefs, owner.lifecycleScope, io,
            { false }, { imported++ }, { fail("Canceled import must not set the system wallpaper") })
        fun await(drain: Boolean = true, condition: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                if (drain) io.drain()
                if (condition()) return
                Thread.yield()
            }
            fail("Operation did not finish")
        }
        try {
            prefs.setActiveProfile("PAPA")
            val source = File(directory, "input.png")
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            try { source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            finally { bitmap.recycle() }
            controller.processSelectedWallpaper(Uri.fromFile(source), "papa_wallpaper_custom.jpg")
            await(drain = false) { io.tasks.isNotEmpty() }
            val reset = SettingsResetController(owner, prefs,
                onSuccess = { resetSucceeded = true }, onFailure = { fail("Reset failed") },
                beforeReset = { cancellationStarted = true; controller.cancelWallpaperImport() })
            reset.reset()
            await(drain = false) { cancellationStarted || resetSucceeded }
            assertFalse("Reset must wait for pending import cleanup", resetSucceeded)
            await { resetSucceeded }
            await { io.tasks.isEmpty() }
            for (profile in listOf("papa", "ruben")) {
                assertTrue(context.getSharedPreferences("${Prefs.FILE}_profile_$profile", Context.MODE_PRIVATE).all.isEmpty())
            }
            assertEquals(0, imported)
            assertFalse(directory.listFiles()!!.any { it.name.startsWith("papa_wallpaper_custom_") })
        } finally {
            owner.registry.currentState = Lifecycle.State.DESTROYED
            io.drain()
            shadowOf(Looper.getMainLooper()).idle()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben").forEach {
                application.deleteSharedPreferences(prefix + it)
            }
            directory.deleteRecursively()
        }
    }
}
