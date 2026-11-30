package com.ruben.launcherruby.ui.main.profile

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ProfilePhotoSelectionTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun resetDuringImportKeepsTheFileUntilTheStaleImportIsDiscarded() {
        val target = instrumentation.targetContext
        val prefix = "photo-reset-${UUID.randomUUID()}-"
        val directory = File(target.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = directory
            override fun getSharedPreferences(name: String, mode: Int) = target.getSharedPreferences(prefix + name, mode)
        }
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val copied = CountDownLatch(1)
        val resume = CompletableDeferred<Unit>()
        lateinit var destination: File
        lateinit var controller: ProfilePhotoSelectionController
        var saved = 0
        try {
            instrumentation.runOnMainSync {
                controller = ProfilePhotoSelectionController(context, prefs, scope, { _, _ -> saved++ }) { _, name ->
                    withContext(Dispatchers.IO + NonCancellable) {
                        destination = File(directory, name).also { writeImage(it, Color.RED) }
                        copied.countDown()
                        resume.await()
                        destination.path
                    }
                }
                controller.select(ProfilePhotoSlot.PAPA, Uri.parse("photo"))
            }
            assertTrue(copied.await(5, TimeUnit.SECONDS))
            assertTrue(ProfilePrefsManager(context).clearAllSettings())
            assertTrue(destination.isFile)
            resume.complete(Unit)
            await { scope.coroutineContext[Job]!!.children.none() }
            assertNull(prefs.getString(Prefs.Key.FOTO_PAPA, null))
            assertFalse(destination.exists())
            assertEquals(0, saved)
        } finally {
            resume.complete(Unit)
            instrumentation.runOnMainSync { controller.release(); scope.cancel() }
            await { scope.coroutineContext[Job]!!.children.none() }
            directory.deleteRecursively()
            listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")
                .forEach { target.deleteSharedPreferences(prefix + it) }
        }
    }

    @Test fun anOldImportFinishingLastCannotReplaceTheLatestSelectionOrTheOtherProfile() {
        val target = instrumentation.targetContext
        val directory = File(target.cacheDir, "photo-select-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = directory
        }
        val prefsName = "photo-select-${UUID.randomUUID()}"
        val prefs = target.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val releaseOld = CompletableDeferred<Unit>()
        val oldStarted = CountDownLatch(1)
        val oldWritten = CountDownLatch(1)
        val saved = mutableListOf<ProfilePhotoSlot>()
        lateinit var controller: ProfilePhotoSelectionController
        instrumentation.runOnMainSync {
            controller = ProfilePhotoSelectionController(context, prefs, scope, { slot, _ -> saved.add(slot) }) { uri, name ->
                // Simulate a provider that keeps copying despite cancellation.
                withContext(Dispatchers.IO + NonCancellable) {
                    if (uri.toString() == "old") {
                        oldStarted.countDown()
                        releaseOld.await()
                    }
                    File(directory, name).apply {
                        writeImage(this, if (uri.toString() == "new") Color.BLUE else Color.RED)
                        if (uri.toString() == "old") oldWritten.countDown()
                    }.path
                }
            }
            controller.select(ProfilePhotoSlot.PAPA, Uri.parse("old"))
        }
        try {
            assertTrue(oldStarted.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                controller.select(ProfilePhotoSlot.PAPA, Uri.parse("new"))
                controller.select(ProfilePhotoSlot.RUBEN, Uri.parse("other"))
            }
            await { prefs.contains(Prefs.Key.FOTO_PAPA) && prefs.contains(Prefs.Key.FOTO_RUBEN) }
            releaseOld.complete(Unit)
            assertTrue(oldWritten.await(5, TimeUnit.SECONDS))
            await { directory.listFiles()!!.size == 2 && scope.coroutineContext[Job]!!.children.none() }
            assertImageColor(File(prefs.getString(Prefs.Key.FOTO_PAPA, "")!!), Color.BLUE)
            assertImageColor(File(prefs.getString(Prefs.Key.FOTO_RUBEN, "")!!), Color.RED)
            instrumentation.runOnMainSync { assertEquals(2, saved.size) }
        } finally {
            releaseOld.complete(Unit)
            instrumentation.runOnMainSync { controller.release(); scope.cancel() }
            await { scope.coroutineContext[Job]!!.children.none() }
            directory.deleteRecursively()
            target.deleteSharedPreferences(prefsName)
        }
    }

    @Test fun invalidImageAndFailedCommitKeepThePreviousPhoto() {
        for (corrupt in listOf(true, false)) {
            val target = instrumentation.targetContext
            val directory = File(target.cacheDir, "photo-failure-${UUID.randomUUID()}").apply { mkdirs() }
            val context = object : ContextWrapper(target) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir() = directory
            }
            val prefsName = "photo-failure-${UUID.randomUUID()}"
            val stored = target.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            val old = File(directory, "foto_papa_perfil.jpg").also { writeImage(it, Color.RED) }
            stored.edit().putString(Prefs.Key.FOTO_PAPA, old.path).commit()
            val prefs = if (corrupt) stored else object : SharedPreferences by stored {
                override fun edit(): SharedPreferences.Editor {
                    val editor = stored.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun commit(): Boolean {
                            assertNotEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                            assertTrue(old.isFile)
                            editor.commit()
                            return false
                        }
                    }
                }
            }
            val source = File(directory, "source.png").apply {
                if (corrupt) writeText("broken") else writeImage(this, Color.BLUE)
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val failures = java.util.concurrent.atomic.AtomicInteger()
            var saved = 0
            lateinit var controller: ProfilePhotoSelectionController
            try {
                instrumentation.runOnMainSync {
                    controller = ProfilePhotoSelectionController(context, prefs, scope,
                        { _, _ -> saved++ }, onFailure = { failures.incrementAndGet() })
                    controller.select(ProfilePhotoSlot.PAPA, Uri.fromFile(source))
                }
                await { failures.get() == 1 && scope.coroutineContext[Job]!!.children.none() }
                assertEquals(0, saved)
                assertEquals(old.path, stored.getString(Prefs.Key.FOTO_PAPA, null))
                assertImageColor(old, Color.RED)
                if (corrupt) assertFalse(directory.listFiles()!!.any { it.name.startsWith("foto_papa_perfil_") })
            } finally {
                instrumentation.runOnMainSync { controller.release(); scope.cancel() }
                await { scope.coroutineContext[Job]!!.children.none() }
                directory.deleteRecursively()
                target.deleteSharedPreferences(prefsName)
            }
        }
    }

    @Test fun cancellationWhileCommittingKeepsTheDurableNewPhoto() {
        val target = instrumentation.targetContext
        val directory = File(target.cacheDir, "photo-commit-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = directory
        }
        val name = "photo-commit-${UUID.randomUUID()}"
        val stored = target.getSharedPreferences(name, Context.MODE_PRIVATE)
        val old = File(directory, "foto_papa_perfil.jpg").also { writeImage(it, Color.RED) }
        val source = File(directory, "source.png").also { writeImage(it, Color.BLUE) }
        stored.edit().putString(Prefs.Key.FOTO_PAPA, old.path).commit()
        val committing = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val prefs = object : SharedPreferences by stored {
            override fun edit(): SharedPreferences.Editor {
                val editor = stored.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun commit(): Boolean {
                        committing.countDown()
                        check(releaseCommit.await(5, TimeUnit.SECONDS))
                        assertTrue("Previous file deleted before commit", old.isFile)
                        return editor.commit()
                    }
                }
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var callbacks = 0
        lateinit var controller: ProfilePhotoSelectionController
        try {
            instrumentation.runOnMainSync {
                controller = ProfilePhotoSelectionController(context, prefs, scope, { _, _ -> callbacks++ })
                controller.select(ProfilePhotoSlot.PAPA, Uri.fromFile(source))
            }
            assertTrue(committing.await(5, TimeUnit.SECONDS))
            assertEquals(old.path, stored.getString(Prefs.Key.FOTO_PAPA, null))
            instrumentation.runOnMainSync { controller.release() }
            releaseCommit.countDown()
            await { scope.coroutineContext[Job]!!.children.none() }
            assertEquals(0, callbacks)
            val current = File(stored.getString(Prefs.Key.FOTO_PAPA, null)!!)
            assertNotEquals(old.path, current.path)
            assertImageColor(current, Color.BLUE)
            assertFalse(old.exists())
        } finally {
            releaseCommit.countDown()
            instrumentation.runOnMainSync { controller.release(); scope.cancel() }
            await { scope.coroutineContext[Job]!!.children.none() }
            directory.deleteRecursively()
            target.deleteSharedPreferences(name)
        }
    }

    private fun writeImage(file: File, color: Int) {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { bitmap.recycle() }
    }

    private fun assertImageColor(file: File, color: Int) {
        val bitmap = BitmapFactory.decodeFile(file.path)!!
        try { assertEquals(color, bitmap.getPixel(0, 0)) } finally { bitmap.recycle() }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            instrumentation.waitForIdleSync()
            if (condition()) return
            Thread.sleep(10)
        }
        error("Photo selection did not finish")
    }
}
