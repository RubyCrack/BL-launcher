package com.ruben.launcherruby.ui.main.profile

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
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
                        writeText(uri.toString())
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
            await { directory.listFiles()!!.size == 2 }
            assertEquals("new", File(prefs.getString(Prefs.Key.FOTO_PAPA, "")!!).readText())
            assertEquals("other", File(prefs.getString(Prefs.Key.FOTO_RUBEN, "")!!).readText())
            instrumentation.runOnMainSync { assertEquals(2, saved.size) }
        } finally {
            releaseOld.complete(Unit)
            instrumentation.runOnMainSync { controller.release(); scope.cancel() }
            await { scope.coroutineContext[Job]!!.children.none() }
            directory.deleteRecursively()
            target.deleteSharedPreferences(prefsName)
        }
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
