package com.ruben.launcherruby.features.maps

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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

/** Uses the platform animator; marker writes are counted without starting the Maps renderer. */
@RunWith(AndroidJUnit4::class)
class MapMarkerAnimatorRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun shortBudgetPreservesTheExactFinalPose() = measure(50L)
    @Test fun calmBudgetPreservesTheExactFinalPose() = measure(200L)

    private fun measure(intervalMs: Long) = Fixture(intervalMs).use { f ->
        val scale = Settings.Global.getFloat(instrumentation.targetContext.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        org.junit.Assume.assumeTrue("This bounded runtime probe supports animation scales 0 through 10",
            scale.isFinite() && scale in 0f..10f)
        val completed = CountDownLatch(1)
        var callbacks = 0
        f.main {
            f.animator.addUpdateListener { callbacks++ }
            f.animator.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { completed.countDown() }
            })
            f.controller.update(DESTINATION, 90f, 10f, 1_000L)
            if (!ValueAnimator.areAnimatorsEnabled()) completed.countDown()
        }
        assertTrue("Native animation did not finish", completed.await((1_000f * scale).toLong() + 3_000L, TimeUnit.MILLISECONDS))
        f.main {
            assertEquals(DESTINATION, f.marker.position)
            assertEquals(90f, f.marker.rotation, 0f)
            if (ValueAnimator.areAnimatorsEnabled()) assertTrue(callbacks >= f.marker.positionWrites)
            assertFalse(f.animator.isStarted)
            Log.i("MapAnimatorProbe", "intervalMs=$intervalMs callbacks=$callbacks positionWrites=${f.marker.positionWrites} rotationWrites=${f.marker.rotationWrites} finalFraction=${f.animator.animatedFraction}")
        }
    }

    @Test fun pauseCancelsTheNativeAnimatorAndResumePublishesTheLatestTarget() = Fixture(50L).use { f ->
        val paused = CountDownLatch(1)
        var pauseRequested = false
        var enabled = false
        f.main { enabled = ValueAnimator.areAnimatorsEnabled() }
        org.junit.Assume.assumeTrue("This pause exercise requires animations enabled", enabled)
        f.main {
            f.animator.addUpdateListener {
                if (!pauseRequested && it.animatedFraction > 0f) {
                    pauseRequested = true
                    Handler(Looper.getMainLooper()).post {
                        f.controller.pause()
                        paused.countDown()
                    }
                }
            }
            f.controller.update(DESTINATION, 90f, 10f, 2_000L)
        }
        assertTrue(paused.await(3, TimeUnit.SECONDS))
        f.main {
            assertFalse(f.animator.isStarted)
            assertFalse(f.animator.isRunning)
            val position = f.marker.position
            val writes = f.marker.positionWrites
            f.controller.update(LATEST, 180f, 10f, 1_000L)
            assertEquals(position, f.marker.position)
            assertEquals(writes, f.marker.positionWrites)
            f.controller.resume()
            assertEquals(LATEST, f.marker.position)
            assertEquals(180f, f.marker.rotation, 0f)
            assertFalse(f.animator.isStarted)
        }
    }

    private inner class Fixture(intervalMs: Long) : AutoCloseable {
        val marker = CountingMarker()
        lateinit var controller: MapMarkerMotionController
        lateinit var animator: ValueAnimator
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
                animator = owner.javaClass.getDeclaredField("animator").apply { isAccessible = true }.get(owner) as ValueAnimator
            }
        }
        fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
        override fun close() = main {
            animator.removeAllListeners()
            controller.release()
        }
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
