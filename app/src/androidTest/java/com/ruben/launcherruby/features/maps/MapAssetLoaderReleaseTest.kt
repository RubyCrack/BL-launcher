package com.ruben.launcherruby.features.maps

import android.graphics.Bitmap
import android.os.Looper
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.dynamic.ObjectWrapper
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.MapStyleOptions
import com.ruben.launcherruby.R
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MapAssetLoaderReleaseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun descriptorFailureDropsItsWaitersAndTheNextRequestsCanRetryTogether() {
        val decoded = CopyOnWriteArrayList<Bitmap>()
        var callbacks = 0
        lateinit var loader: MapAssetLoader
        val context = instrumentation.targetContext.applicationContext
        instrumentation.runOnMainSync {
            loader = MapAssetLoader {
                decoded += it
                if (decoded.size == 1) error("Descriptor temporarily unavailable")
                BitmapDescriptor(ObjectWrapper.wrap(it))
            }
        }
        try {
            instrumentation.runOnMainSync {
                repeat(2) { loader.loadCarIcon(context) { _, _ -> callbacks++ } }
                drainIoWhileMainIsBlocked(loader)
            }
            instrumentation.waitForIdleSync()
            assertEquals(0, callbacks)
            assertTrue(decoded.single().isRecycled)
            instrumentation.runOnMainSync {
                repeat(2) { loader.loadCarIcon(context) { _, _ -> callbacks++ } }
                drainIoWhileMainIsBlocked(loader)
            }
            instrumentation.waitForIdleSync()
            assertEquals(2, callbacks)
            assertEquals(2, decoded.size)
            assertFalse(decoded.last().isRecycled)
        } finally {
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(ioExecutor(loader).awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            decoded.filterNot { it.isRecycled }.forEach(Bitmap::recycle)
        }
    }

    @Test fun reentrantRequestsUseTheCacheAndReleaseStopsTheRemainingSharedDeliveries() {
        val decoded = CopyOnWriteArrayList<Bitmap>()
        var callbacks = 0
        lateinit var loader: MapAssetLoader
        val context = instrumentation.targetContext.applicationContext
        instrumentation.runOnMainSync {
            loader = MapAssetLoader { decoded += it; BitmapDescriptor(ObjectWrapper.wrap(it)) }
        }
        try {
            instrumentation.runOnMainSync {
                loader.loadCarIcon(context) { bitmap, descriptor ->
                    callbacks++
                    loader.loadCarIcon(context) { cached, cachedDescriptor ->
                        assertSame(bitmap, cached)
                        assertSame(descriptor, cachedDescriptor)
                        assertFalse(cached.isRecycled)
                        callbacks++
                    }
                    loader.release()
                }
                loader.loadCarIcon(context) { _, _ -> callbacks++ }
                drainIoWhileMainIsBlocked(loader)
            }
            instrumentation.waitForIdleSync()
            assertEquals("A shared waiter must not receive a recycled bitmap after release", 2, callbacks)
            assertTrue(decoded.single().isRecycled)
        } finally {
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(ioExecutor(loader).awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            decoded.filterNot { it.isRecycled }.forEach(Bitmap::recycle)
        }
    }

    @Test fun coincidentIconRequestsShareOneDecodeAndTheSameCachedBitmap() {
        val decoded = CopyOnWriteArrayList<Bitmap>()
        val delivered = mutableListOf<Bitmap>()
        lateinit var loader: MapAssetLoader
        instrumentation.runOnMainSync {
            loader = MapAssetLoader { decoded += it; BitmapDescriptor(ObjectWrapper.wrap(it)) }
        }
        try {
            instrumentation.runOnMainSync {
                repeat(3) {
                    loader.loadCarIcon(instrumentation.targetContext.applicationContext) { bitmap, _ -> delivered += bitmap }
                }
                drainIoWhileMainIsBlocked(loader)
            }
            instrumentation.waitForIdleSync()
            assertEquals("Coincident requests must not decode the same asset repeatedly", 1, decoded.size)
            assertEquals(3, delivered.size)
            delivered.forEach { assertSame(decoded.single(), it) }
            instrumentation.runOnMainSync {
                loader.loadCarIcon(instrumentation.targetContext.applicationContext) { bitmap, _ ->
                    assertSame(decoded.single(), bitmap)
                }
            }
        } finally {
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(ioExecutor(loader).awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            decoded.filterNot { it.isRecycled }.forEach(Bitmap::recycle)
        }
    }

    @Test fun releaseRecyclesEveryIconAllocatedForCoincidentRequests() {
        val decoded = CopyOnWriteArrayList<Bitmap>()
        lateinit var loader: MapAssetLoader
        instrumentation.runOnMainSync {
            loader = MapAssetLoader { decoded += it; BitmapDescriptor(ObjectWrapper.wrap(it)) }
        }
        try {
            instrumentation.runOnMainSync {
                repeat(3) { loader.loadCarIcon(instrumentation.targetContext.applicationContext) { _, _ -> } }
                drainIoWhileMainIsBlocked(loader)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(ioExecutor(loader).awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertFalse(decoded.isEmpty())
            assertTrue("No decoded bitmap may be orphaned by another pending delivery", decoded.all { it.isRecycled })
        } finally {
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(ioExecutor(loader).awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            decoded.filterNot { it.isRecycled }.forEach(Bitmap::recycle)
        }
    }

    @Test fun assetsAreLoadedInOrderOffMainAndDeliveredToMainWithReusableCaches() {
        val priority = AtomicInteger()
        val decodingThread = AtomicReference<Thread>()
        val bitmap = AtomicReference<Bitmap>()
        val callbacks = mutableListOf<String>()
        val context = instrumentation.targetContext.applicationContext
        lateinit var loader: MapAssetLoader
        lateinit var worker: ExecutorService
        instrumentation.runOnMainSync {
            loader = MapAssetLoader {
                decodingThread.set(Thread.currentThread())
                priority.set(Process.getThreadPriority(Process.myTid()))
                BitmapDescriptor(ObjectWrapper.wrap(it))
            }
            worker = ioExecutor(loader)
        }
        try {
            instrumentation.runOnMainSync {
                loader.loadStyle(R.raw.map_style_dark, context) {
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    callbacks += "style"
                }
                loader.loadCarIcon(context) { decoded, _ ->
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    bitmap.set(decoded)
                    callbacks += "icon"
                }
                drainIoWhileMainIsBlocked(loader)
                assertTrue("Main delivery remains queued", callbacks.isEmpty())
            }
            instrumentation.waitForIdleSync()
            assertNotSame(Looper.getMainLooper().thread, decodingThread.get())
            assertEquals(Process.THREAD_PRIORITY_BACKGROUND, priority.get())
            assertEquals(listOf("style", "icon"), callbacks)
            instrumentation.runOnMainSync {
                loader.loadStyle(R.raw.map_style_dark, context) { callbacks += "cached style" }
                loader.loadCarIcon(context) { cached, _ ->
                    assertSame(bitmap.get(), cached)
                    callbacks += "cached icon"
                }
                assertEquals(listOf("style", "icon", "cached style", "cached icon"), callbacks)
            }
        } finally {
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(worker.awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
        }
        assertTrue(requireNotNull(bitmap.get()).isRecycled)
    }

    @Test fun releaseSkipsQueuedAssetsAndRejectsFurtherRequestsWithoutWaitingForTheWorker() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val decodes = AtomicInteger()
        var callbacks = 0
        lateinit var loader: MapAssetLoader
        lateinit var worker: ExecutorService
        val context = instrumentation.targetContext.applicationContext
        instrumentation.runOnMainSync {
            loader = MapAssetLoader { decodes.incrementAndGet(); BitmapDescriptor(ObjectWrapper.wrap(it)) }
            worker = ioExecutor(loader)
        }
        try {
            worker.execute { entered.countDown(); check(unblock.await(5, TimeUnit.SECONDS)) }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                loader.loadStyle(R.raw.map_style_dark, context) { callbacks++ }
                loader.loadCarIcon(context) { _, _ -> callbacks++ }
                loader.release()
                // Requests after retirement must not be submitted to the closed executor.
                loader.loadStyle(R.raw.map_style_dark, context) { callbacks++ }
                loader.loadCarIcon(context) { _, _ -> callbacks++ }
                assertEquals(1L, unblock.count)
                assertTrue(worker.isShutdown)
            }
        } finally {
            unblock.countDown()
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(worker.awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
        }
        assertEquals(0, decodes.get())
        assertEquals(0, callbacks)
    }

    @Test fun cachedStyleRequestInvalidatesAnOlderPendingDifferentStyle() {
        lateinit var loader: MapAssetLoader
        lateinit var worker: ExecutorService
        val original = AtomicReference<MapStyleOptions>()
        val returned = AtomicReference<MapStyleOptions>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var obsoleteDelivered = false
        val context = instrumentation.targetContext.applicationContext
        instrumentation.runOnMainSync {
            loader = MapAssetLoader()
            loader.loadStyle(R.raw.map_style_dark, context, original::set)
            worker = ioExecutor(loader)
        }
        try {
            drainAndDeliverStyle(loader)
            assertNotNull(original.get())
            worker.execute { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                loader.loadStyle(R.raw.map_style_rose_dusk, context) { obsoleteDelivered = true }
                loader.loadStyle(R.raw.map_style_dark, context, returned::set)
                assertSame(original.get(), returned.get())
            }
            release.countDown()
            drainAndDeliverStyle(loader)
            instrumentation.runOnMainSync {
                assertFalse("An older request must not replace the final cached selection", obsoleteDelivered)
                returned.set(null)
                loader.loadStyle(R.raw.map_style_dark, context, returned::set)
                assertSame("The latest cached style must remain reusable", original.get(), returned.get())
            }
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { loader.release() }
            assertTrue(worker.awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
        }
    }

    private fun drainAndDeliverStyle(loader: MapAssetLoader) {
        instrumentation.runOnMainSync { drainIoWhileMainIsBlocked(loader) }
        instrumentation.waitForIdleSync()
    }

    @Test fun releaseRecyclesDecodedBitmapWhoseMainDeliveryIsStillQueued() {
        val decoded = AtomicReference<Bitmap>()
        var delivered = false
        lateinit var worker: ExecutorService
        instrumentation.runOnMainSync {
            val loader = MapAssetLoader { bitmap ->
                decoded.set(bitmap)
                BitmapDescriptor(ObjectWrapper.wrap(bitmap))
            }
            try {
                loader.loadCarIcon(instrumentation.targetContext.applicationContext) { _, _ -> delivered = true }
                worker = ioExecutor(loader)
                drainIoWhileMainIsBlocked(loader)
                assertFalse(requireNotNull(decoded.get()).isRecycled)
                loader.release()
            } finally {
                loader.release()
            }
        }
        instrumentation.waitForIdleSync()
        assertTrue(requireNotNull(decoded.get()).isRecycled)
        assertFalse(delivered)
        assertTrue(worker.awaitTermination(3, TimeUnit.SECONDS))
    }

    @Test fun descriptorFailureRecyclesTheOwnedBitmapWithoutPublishingIt() {
        val decoded = AtomicReference<Bitmap>()
        var delivered = false
        lateinit var worker: ExecutorService
        instrumentation.runOnMainSync {
            val loader = MapAssetLoader { bitmap ->
                decoded.set(bitmap)
                throw IllegalStateException("descriptor unavailable")
            }
            try {
                loader.loadCarIcon(instrumentation.targetContext.applicationContext) { _, _ -> delivered = true }
                worker = ioExecutor(loader)
                drainIoWhileMainIsBlocked(loader)
                assertTrue(requireNotNull(decoded.get()).isRecycled)
            } finally {
                loader.release()
            }
        }
        instrumentation.waitForIdleSync()
        assertFalse(delivered)
        assertTrue(worker.awaitTermination(3, TimeUnit.SECONDS))
    }

    private fun drainIoWhileMainIsBlocked(loader: MapAssetLoader) {
        val drained = CountDownLatch(1)
        ioExecutor(loader).execute { drained.countDown() }
        assertTrue("Decode task must finish before release", drained.await(3, TimeUnit.SECONDS))
    }

    private fun ioExecutor(loader: MapAssetLoader): ExecutorService =
        loader.javaClass.getDeclaredField("ioExecutor").apply { isAccessible = true }
            .get(loader) as ExecutorService
}
