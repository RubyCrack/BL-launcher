package com.ruben.launcherruby.features.maps

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.dynamic.ObjectWrapper
import com.google.android.gms.maps.model.BitmapDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MapAssetLoaderReleaseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun releaseRecyclesDecodedBitmapWhoseMainDeliveryIsStillQueued() {
        val decoded = AtomicReference<Bitmap>()
        var delivered = false
        lateinit var thread: HandlerThread
        instrumentation.runOnMainSync {
            val loader = MapAssetLoader { bitmap ->
                decoded.set(bitmap)
                BitmapDescriptor(ObjectWrapper.wrap(bitmap))
            }
            try {
                loader.loadCarIcon(instrumentation.targetContext.applicationContext) { _, _ -> delivered = true }
                thread = ioThread(loader)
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
        thread.join(3_000)
        assertFalse(thread.isAlive)
    }

    @Test fun descriptorFailureRecyclesTheOwnedBitmapWithoutPublishingIt() {
        val decoded = AtomicReference<Bitmap>()
        var delivered = false
        lateinit var thread: HandlerThread
        instrumentation.runOnMainSync {
            val loader = MapAssetLoader { bitmap ->
                decoded.set(bitmap)
                throw IllegalStateException("descriptor unavailable")
            }
            try {
                loader.loadCarIcon(instrumentation.targetContext.applicationContext) { _, _ -> delivered = true }
                thread = ioThread(loader)
                drainIoWhileMainIsBlocked(loader)
                assertTrue(requireNotNull(decoded.get()).isRecycled)
            } finally {
                loader.release()
            }
        }
        instrumentation.waitForIdleSync()
        assertFalse(delivered)
        thread.join(3_000)
        assertFalse(thread.isAlive)
    }

    private fun drainIoWhileMainIsBlocked(loader: MapAssetLoader) {
        val handler = loader.javaClass.getDeclaredField("ioHandler").apply { isAccessible = true }
            .get(loader) as Handler
        val drained = CountDownLatch(1)
        assertTrue(handler.post { drained.countDown() })
        assertTrue("Decode task must finish before release", drained.await(3, TimeUnit.SECONDS))
    }

    private fun ioThread(loader: MapAssetLoader): HandlerThread =
        loader.javaClass.getDeclaredField("ioThread").apply { isAccessible = true }
            .get(loader) as HandlerThread
}
