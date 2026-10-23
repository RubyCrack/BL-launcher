package com.ruben.launcherruby.features.music.artwork

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.home.music.HomeAlbumArtAsyncCoordinator
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlbumArtSnapshotCancellationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun cancelledReadsRecycleUndeliveredBitmaps() = verifyCancelledRead { it.cancelSnapshotRead() }
    @Test fun trimmedReadsRecycleUndeliveredBitmaps() = verifyCancelledRead { it.onTrimMemory() }
    @Test fun destroyedReadsRecycleUndeliveredBitmaps() = verifyCancelledRead { it.onDestroy() }

    private fun verifyCancelledRead(cancel: (HomeAlbumArtAsyncCoordinator) -> Unit) {
        Fixture().use { f ->
            lateinit var job: Job
            var delivered = false
            val coordinator = HomeAlbumArtAsyncCoordinator(f.scope, f.store::read, f.store::write,
                cachedRadioIcon = { null }, loadRadioIconValue = { null })
            instrumentation.runOnMainSync {
                coordinator.readSnapshot(f.key, canDeliver = { true }) { delivered = true }
                job = coordinator.javaClass.getDeclaredField("snapshotReadJob").apply { isAccessible = true }
                    .get(coordinator) as Job
            }
            assertTrue(f.decoded.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { cancel(coordinator) }
            f.release.countDown()
            runBlocking { withTimeout(3_000L) { job.join() } }
            assertFalse(delivered)
            assertTrue("Undelivered snapshot bitmap must be recycled", requireNotNull(f.bitmap.get()).isRecycled)
        }
    }

    @Test fun deliveredReadTransfersAValidBitmapAndWritingDoesNotRecycleItsInput() {
        Fixture().use { f ->
            f.release.countDown()
            val delivered = runBlocking { withContext(Dispatchers.Main) { f.store.read(f.key) } }
            assertSame(f.bitmap.get(), delivered)
            assertNotNull(delivered)
            assertFalse(requireNotNull(delivered).isRecycled)
            assertEquals(Bitmap.Config.RGB_565, delivered.config)
            delivered.recycle()
        }
    }

    @Test fun aCancelledIoCallerAlsoReleasesTheDecodedBitmap() {
        Fixture().use { f ->
            val delivered = java.util.concurrent.atomic.AtomicBoolean()
            val job = f.scope.launch(Dispatchers.IO) {
                f.store.read(f.key)
                delivered.set(true)
            }
            assertTrue(f.decoded.await(3, TimeUnit.SECONDS))
            job.cancel()
            f.release.countDown()
            runBlocking { withTimeout(3_000L) { job.join() } }
            assertFalse(delivered.get())
            assertTrue(requireNotNull(f.bitmap.get()).isRecycled)
        }
    }

    private inner class Fixture : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val directory = File(instrumentation.targetContext.cacheDir, "snapshot-cancel-${UUID.randomUUID()}")
        val key = AlbumArtSnapshotKey("RUBEN", "com.example.music")
        val decoded = CountDownLatch(1)
        val release = CountDownLatch(1)
        val bitmap = AtomicReference<Bitmap?>()
        val store: AlbumArtSnapshotStore
        init {
            assertTrue(directory.mkdirs())
            val context = object : ContextWrapper(instrumentation.targetContext) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir(): File = directory
            }
            store = AlbumArtSnapshotStore(context)
            val source = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            try {
                assertTrue(runBlocking { store.write(key, source) })
                assertFalse("The caller owns the input bitmap", source.isRecycled)
            } finally { source.recycle() }
            val disk = store.javaClass.getDeclaredField("diskStore").apply { isAccessible = true }.get(store)
            val codecField = disk.javaClass.getDeclaredField("codec").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val original = codecField.get(disk) as AlbumArtSnapshotCodec<Bitmap>
            codecField.set(disk, object : AlbumArtSnapshotCodec<Bitmap> by original {
                override fun decode(source: File): Bitmap? = original.decode(source)?.also {
                    bitmap.set(it)
                    decoded.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
            })
        }
        override fun close() {
            release.countDown()
            scope.cancel()
            runBlocking { withTimeout(3_000L) { scope.coroutineContext[Job]!!.join() } }
            bitmap.get()?.let { if (!it.isRecycled) it.recycle() }
            assertTrue(directory.deleteRecursively())
        }
    }
}
