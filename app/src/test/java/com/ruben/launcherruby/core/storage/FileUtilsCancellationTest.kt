package com.ruben.launcherruby.core.storage

import android.app.Application
import android.content.ContextWrapper
import android.net.Uri
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FileUtilsCancellationTest {
    @Test fun concurrentCopiesRemainAtomicAndFailuresPreserveThePreviousFile() = runBlocking {
        val target = RuntimeEnvironment.getApplication()
        val directory = File(target.cacheDir, "copy-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) { override fun getFilesDir() = directory }
        try {
            val a = File(directory, "a").apply { writeBytes(ByteArray(64_000) { 1 }) }
            val b = File(directory, "b").apply { writeBytes(ByteArray(64_000) { 2 }) }
            val first = async { FileUtils.guardarImagenLocal(context, Uri.fromFile(a), "destination") }
            val second = async { FileUtils.guardarImagenLocal(context, Uri.fromFile(b), "destination") }
            assertNotNull(first.await())
            assertNotNull(second.await())
            val destination = File(directory, "destination")
            val before = destination.readBytes()
            assertTrue(before.contentEquals(a.readBytes()) || before.contentEquals(b.readBytes()))
            assertNull(FileUtils.guardarImagenLocal(context, Uri.fromFile(File(directory, "missing")), "destination"))
            assertArrayEquals(before, destination.readBytes())
            assertNull(FileUtils.guardarImagenLocal(context, Uri.fromFile(File(directory, "empty").apply { createNewFile() }), "destination"))
            assertArrayEquals(before, destination.readBytes())
            assertFalse(directory.listFiles()!!.any { it.extension == "tmp" })
        } finally { directory.deleteRecursively() }
    }

    @Test fun cancellingAProviderReadMustReleaseTheSharedStorageLane() {
        val application = RuntimeEnvironment.getApplication()
        val folder = File(application.cacheDir, "storage-audit-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(application) { override fun getFilesDir() = folder }
        val uri = Uri.parse("content://noncold-audit/blocked-image")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closedLatch = CountDownLatch(1)
        val storageProbeEntered = CountDownLatch(1)
        val closed = AtomicBoolean()
        shadowOf(context.contentResolver).registerInputStream(uri, object : InputStream() {
            override fun read(): Int {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "Test provider was not released" }
                return -1
            }
            override fun close() { closed.set(true); closedLatch.countDown(); release.countDown() }
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val copy = scope.launch { FileUtils.guardarImagenLocal(context, uri, "audit.jpg") }
        var probe: kotlinx.coroutines.Job? = null
        try {
            assertTrue("Provider must enter its blocking read", entered.await(3, TimeUnit.SECONDS))
            copy.cancel()
            probe = scope.launch(DispatcherProvider.storage) { storageProbeEntered.countDown() }
            val responsive = storageProbeEntered.await(400, TimeUnit.MILLISECONDS)
            val closedAsync = closedLatch.await(1, TimeUnit.SECONDS)
            println("After cancellation: copyCompleted=${copy.isCompleted}, providerClosed=${closed.get()}, storageProbeEntered=$responsive")
            assertTrue("Cancelled image provider still monopolizes the shared storage lane", responsive)
            assertTrue("Cancellation must close the provider stream", closedAsync && closed.get())
        } finally {
            release.countDown()
            runBlocking { copy.join(); probe?.join() }
            scope.cancel()
            folder.deleteRecursively()
        }
    }

    @Test fun rejectsPathTraversalAndOversizedStreams() = runBlocking {
        val target = RuntimeEnvironment.getApplication()
        val directory = File(target.cacheDir, "bounds-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) { override fun getFilesDir() = directory }
        try {
            val validSrc = File(directory, "src.bin").apply { writeBytes(ByteArray(128) { 7 }) }
            val existing = File(directory, "keep.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

            for (badName in listOf("", " ", ".", "..", "../escape.jpg", "sub/file.jpg", "sub\\file.jpg")) {
                assertNull("Must reject $badName", FileUtils.guardarImagenLocal(context, Uri.fromFile(validSrc), badName))
            }
            val outsideDir = File(target.cacheDir, "outside-${System.nanoTime()}").apply { mkdirs() }
            try {
                val outsideTarget = File(outsideDir, "secret.jpg")
                val link = File(directory, "link.jpg")
                java.nio.file.Files.createSymbolicLink(link.toPath(), outsideTarget.toPath())
                assertNull("Must reject symlink escaping filesDir", FileUtils.guardarImagenLocal(context, Uri.fromFile(validSrc), "link.jpg"))
                assertFalse(outsideTarget.exists())
            } finally {
                outsideDir.deleteRecursively()
            }

            val hugeUri = Uri.parse("content://bounds-audit/huge")
            val limitPlusOne = FileUtils.MAX_IMPORT_BYTES + 1L
            shadowOf(context.contentResolver).registerInputStream(hugeUri, object : InputStream() {
                private var remaining = limitPlusOne
                override fun read(): Int = if (remaining-- > 0) 1 else -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0L) return -1
                    val n = minOf(len.toLong(), remaining).toInt()
                    remaining -= n
                    return n
                }
            })
            assertNull(FileUtils.guardarImagenLocal(context, hugeUri, "keep.jpg"))
            assertArrayEquals(byteArrayOf(1, 2, 3), existing.readBytes())
            assertFalse(directory.listFiles()!!.any { it.extension == "tmp" })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun cancellingWhileOpenBlocksFiresCancellationSignalAndReleasesStorageLane() {
        val application = RuntimeEnvironment.getApplication()
        val folder = File(application.cacheDir, "open-cancel-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(application) { override fun getFilesDir() = folder }
        val uri = Uri.parse("content://open-cancel/stalled")
        val enteredOpen = CountDownLatch(1)
        val signalFired = CountDownLatch(1)
        val storageProbeEntered = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val copy = scope.launch {
            FileUtils.guardarImagenLocal(context, uri, "open.jpg") { _, _, signal ->
                signal.setOnCancelListener { signalFired.countDown() }
                enteredOpen.countDown()
                check(signalFired.await(5, TimeUnit.SECONDS)) { "CancellationSignal was not fired" }
                null
            }
        }
        var probe: kotlinx.coroutines.Job? = null
        try {
            assertTrue(enteredOpen.await(3, TimeUnit.SECONDS))
            copy.cancel()
            assertTrue("Cancellation must trigger CancellationSignal during open", signalFired.await(1, TimeUnit.SECONDS))
            probe = scope.launch(DispatcherProvider.storage) { storageProbeEntered.countDown() }
            assertTrue("Storage lane must stay responsive", storageProbeEntered.await(1, TimeUnit.SECONDS))
        } finally {
            signalFired.countDown()
            runBlocking { copy.join(); probe?.join() }
            scope.cancel()
            folder.deleteRecursively()
        }
    }

    @Test fun stalledCloseOnFirstCancelledImportDoesNotBlockSecondClose() {
        val application = RuntimeEnvironment.getApplication()
        val folder = File(application.cacheDir, "two-closes-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(application) { override fun getFilesDir() = folder }
        val uri1 = Uri.parse("content://two-closes/first")
        val uri2 = Uri.parse("content://two-closes/second")
        val read1 = CountDownLatch(1)
        val read2 = CountDownLatch(1)
        val close1Entered = CountDownLatch(1)
        val releaseClose1 = CountDownLatch(1)
        val close2Done = CountDownLatch(1)
        val releaseRead2 = CountDownLatch(1)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val copy1 = scope.launch {
            FileUtils.guardarImagenLocal(context, uri1, "first.jpg") { _, _, _ ->
                object : InputStream() {
                    override fun read(): Int {
                        read1.countDown()
                        check(releaseClose1.await(5, TimeUnit.SECONDS)) { "first read blocked" }
                        return -1
                    }
                    override fun close() {
                        close1Entered.countDown()
                        releaseClose1.await(5, TimeUnit.SECONDS)
                    }
                }
            }
        }
        val copy2 = scope.launch {
            FileUtils.guardarImagenLocal(context, uri2, "second.jpg") { _, _, _ ->
                object : InputStream() {
                    override fun read(): Int {
                        read2.countDown()
                        check(releaseRead2.await(5, TimeUnit.SECONDS)) { "second read blocked" }
                        return -1
                    }
                    override fun close() {
                        releaseRead2.countDown()
                        close2Done.countDown()
                    }
                }
            }
        }
        try {
            assertTrue(read1.await(3, TimeUnit.SECONDS))
            assertTrue(read2.await(3, TimeUnit.SECONDS))
            copy1.cancel()
            assertTrue("First close must start", close1Entered.await(2, TimeUnit.SECONDS))
            copy2.cancel()
            assertTrue("Second close must not queue behind stalled first close", close2Done.await(2, TimeUnit.SECONDS))
        } finally {
            releaseClose1.countDown()
            releaseRead2.countDown()
            runBlocking { copy1.join(); copy2.join() }
            scope.cancel()
            folder.deleteRecursively()
        }
    }
}
