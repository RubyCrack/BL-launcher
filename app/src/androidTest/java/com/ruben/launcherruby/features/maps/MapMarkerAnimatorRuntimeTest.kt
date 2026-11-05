package com.ruben.launcherruby.features.maps

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.LatLng
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the bounded Main ticker without starting the Maps renderer. */
@RunWith(AndroidJUnit4::class)
class MapMarkerAnimatorRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun shortBudgetPreservesTheExactFinalPose() = measure(50L)
    @Test fun calmBudgetPreservesTheExactFinalPose() = measure(200L)

    private fun measure(intervalMs: Long) = Fixture(intervalMs).use { f ->
        val completed = CountDownLatch(1)
        val deadlineMs = android.os.SystemClock.elapsedRealtime() + 3_000L
        f.main {
            f.controller.update(DESTINATION, 90f, 10f, 1_000L)
            val handler = Handler(Looper.getMainLooper())
            val check = object : Runnable {
                override fun run() {
                    if (!f.isRunning() || android.os.SystemClock.elapsedRealtime() >= deadlineMs) completed.countDown()
                    else handler.postDelayed(this, 50L)
                }
            }
            handler.post(check)
        }
        assertTrue("Bounded animation did not settle", completed.await(4, TimeUnit.SECONDS))
        f.main {
            assertEquals(DESTINATION, f.marker.position)
            assertEquals(90f, f.marker.rotation, 0f)
            assertFalse(f.isRunning())
            Log.i("MapAnimatorProbe", "intervalMs=$intervalMs positionWrites=${f.marker.positionWrites} rotationWrites=${f.marker.rotationWrites}")
        }
    }

    @Test fun pauseCancelsTheNativeAnimatorAndResumePublishesTheLatestTarget() = Fixture(50L).use { f ->
        val paused = CountDownLatch(1)
        f.main {
            f.controller.update(DESTINATION, 90f, 10f, 2_000L)
            Handler(Looper.getMainLooper()).postDelayed({
                f.controller.pause()
                paused.countDown()
            }, 100L)
        }
        assertTrue(paused.await(3, TimeUnit.SECONDS))
        f.main {
            assertFalse(f.isRunning())
            val position = f.marker.position
            val writes = f.marker.positionWrites
            f.controller.update(LATEST, 180f, 10f, 1_000L)
            assertEquals(position, f.marker.position)
            assertEquals(writes, f.marker.positionWrites)
            f.controller.resume()
            assertEquals(LATEST, f.marker.position)
            assertEquals(180f, f.marker.rotation, 0f)
            assertFalse(f.isRunning())
        }
    }

    private inner class Fixture(intervalMs: Long) : AutoCloseable {
        val marker = CountingMarker()
        lateinit var controller: MapMarkerMotionController
        lateinit var animator: MapMarkerAnimator
        init {
            main {
                controller = MapMarkerMotionController(
                    markerFactory = MapMarkerFactory { _, _ -> marker },
                    positionController = MapPositionController(80f, 1f, 2f, 2f, 6f, 5f,
                        250L, 500L, 100L, 2_000L),
                    shouldFollowCamera = { false }, onInitialPosition = { _, _ -> false },
                    onCameraFrame = { _, _, _ -> }, movingSpeedThresholdMps = 1f,
                    defaultAnimationDurationMs = 950L, publicationIntervalMs = { intervalMs })
                controller.update(ORIGIN, 0f, 10f, 950L)
                val owner = controller.javaClass.getDeclaredField("animator").apply { isAccessible = true }.get(controller)
                animator = owner as MapMarkerAnimator
            }
        }
        fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
        fun isRunning(): Boolean = animator.javaClass.getDeclaredField("running").run {
            isAccessible = true
            getBoolean(animator)
        }
        override fun close() = main { controller.release() }
    }

    private class CountingMarker : MapMarkerHandle {
        var positionWrites = 0
        var rotationWrites = 0
        override var position = ORIGIN
            set(value) { field = value; positionWrites++ }
        override var rotation = 0f
            set(value) { field = value; rotationWrites++ }
        override fun setIcon(icon: BitmapDescriptor) {}
        override fun remove() {}
    }

    private companion object {
        val ORIGIN = LatLng(40.0, -3.0)
        val DESTINATION = LatLng(40.001, -3.0)
        val LATEST = LatLng(40.002, -3.0)
    }
}
