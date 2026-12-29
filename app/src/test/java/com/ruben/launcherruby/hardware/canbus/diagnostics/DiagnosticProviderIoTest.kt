package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticProviderIoTest {
    @Test fun cancelledSafExportDoesNotBlockProfilePersistence() = verifyBlockedExport(cancel = true)

    @Test fun providerDeadlineKeepsTheLocalCopyAndDiscardsLateSuccess() = verifyBlockedExport(cancel = false)

    private fun verifyBlockedExport(cancel: Boolean) = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val context = RuntimeEnvironment.getApplication()
        val attemptedLateWrite = AtomicBoolean(false)
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               args: Array<out String>?, order: String?): Cursor? {
                entered.countDown()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                while (release.count > 0) {
                    check(System.nanoTime() < deadline) { "Test provider was not released" }
                    try { release.await(100, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {
                        // Simulate an OEM provider which ignores Binder cancellation.
                    }
                }
                return MatrixCursor(requireNotNull(projection))
            }
            override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle? {
                if (method == "android:createDocument") attemptedLateWrite.set(true)
                return null
            }
            override fun getType(uri: Uri) = "text/plain"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        }
        provider.attachInfo(context, ProviderInfo().apply { authority = "test.blocking.exports" })
        ShadowContentResolver.registerProviderInternal("test.blocking.exports", provider)
        val sourceDir = File(context.cacheDir, "blocked-export-${System.nanoTime()}").apply { mkdirs() }
        val source = File(sourceDir, "diagnostic_blocking.txt").apply {
            writeText("local report")
            setLastModified(1L)
        }
        repeat(96) { index ->
            File(sourceDir, "diagnostic_$index.txt").apply { writeText("old"); setLastModified(100L + index) }
        }
        val status = DiagnosticLogStorage.TreeDestinationStatus(
            DocumentsContract.buildTreeDocumentUri("test.blocking.exports", "root"), true, "test"
        )
        val timedOut = CompletableDeferred<Unit>()
        val published = AtomicBoolean(false)
        val export = launch(Dispatchers.Default) {
            try {
                withContext(DispatcherProvider.storage) {
                    DiagnosticLogStorage.withProviderIo {
                        try { DiagnosticLogStorage.export(context, source, status) }
                        finally { finished.countDown() }
                    }
                }
                published.set(true)
            } catch (_: IOException) {
                timedOut.complete(Unit)
            }
        }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            DiagnosticLogStorage.pruneAuxiliaryLogs(sourceDir, "diagnostic_")
            assertTrue("Retention must preserve a source while the provider is blocked", source.isFile)
            assertEquals(96, sourceDir.listFiles()!!.size)
            if (cancel) export.cancel()
            val profileSave = async(DispatcherProvider.storage) { true }
            assertTrue("Profile persistence must finish while the provider remains blocked",
                withTimeout(2_000) { profileSave.await() })
            if (cancel) withTimeout(2_000) { export.join() }
            else withTimeout(15_000) { timedOut.await() }
            assertTrue("The cancelled caller must leave the publication lock", finished.await(3, TimeUnit.SECONDS))
            assertTrue("The pending provider still owns its source", DiagnosticLogStorage.isPinned(source))
            assertTrue(source.isFile)
            assertFalse(published.get())
        } finally {
            release.countDown()
            export.cancelAndJoin()
            withTimeout(3_000) {
                while (DiagnosticLogStorage.isPinned(source)) delay(10)
            }
            assertFalse("A late directory listing must not create another copy", attemptedLateWrite.get())
            sourceDir.deleteRecursively()
        }
        assertFalse("Late provider completion must not publish a result", published.get())
    }
}
