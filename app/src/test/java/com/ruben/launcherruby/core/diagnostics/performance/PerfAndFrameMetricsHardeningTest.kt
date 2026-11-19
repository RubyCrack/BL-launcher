package com.ruben.launcherruby.core.diagnostics.performance

import android.Manifest
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PerfAndFrameMetricsHardeningTest {

    @Test
    fun inactivePerfProbeStopReportsFalse() {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(PerfProbe.isActive)
        var result: Boolean? = null
        PerfProbe.stop(context) { saved -> result = saved }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(false, result)
    }

    @Test
    fun inactiveFrameMetricsStopReportsFalse() {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(FrameMetricsLogger.isActive)
        var result: Boolean? = null
        FrameMetricsLogger.stop(context) { saved -> result = saved }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(false, result)
    }

    @Test
    fun attachFramesIsIdempotentOnSameWindow() {
        val activity = mockk<ComponentActivity>(relaxed = true)
        val lifecycle = LifecycleRegistry.createUnsafe(activity)
        val window = mockk<Window>(relaxed = true)
        val decor = View(RuntimeEnvironment.getApplication())
        val listeners = mutableListOf<Window.OnFrameMetricsAvailableListener>()
        val removed = mutableListOf<Window.OnFrameMetricsAvailableListener>()
        every { activity.lifecycle } returns lifecycle
        every { activity.window } returns window
        every { activity.intent } returns null
        every { window.decorView } returns decor
        every { window.addOnFrameMetricsAvailableListener(capture(listeners), any()) } just Runs
        every { window.removeOnFrameMetricsAvailableListener(capture(removed)) } just Runs

        PerfProbe.attachFrames(activity, "Home")
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        try {
            PerfProbe.attachFrames(activity, "Home")
            assertEquals("Repeated attachFrames on same Window must not stack listeners", 1, listeners.size)
        } finally {
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        assertEquals(1, removed.size)
    }

    @Test
    fun frameMetricsExportSurvivesRtcBackwardJumpWithFullLocalDirectory() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val frameDir = File(app.filesDir, "frame_logs").apply { mkdirs() }
        // Populate 12 existing files with future timestamps (simulating RTC jump backwards).
        val futureMs = System.currentTimeMillis() + 86_400_000L
        repeat(12) { index ->
            File(frameDir, "frames_future_$index.txt").apply {
                writeText("old $index")
                setLastModified(futureMs + index * 1000L)
            }
        }

        FrameMetricsLogger.start(app)
        assertTrue(FrameMetricsLogger.isActive)
        val latch = CountDownLatch(1)
        val saved = AtomicBoolean(false)
        FrameMetricsLogger.stop(app) { ok ->
            saved.set(ok)
            latch.countDown()
        }

        val deadline = System.currentTimeMillis() + 5_000L
        while (latch.count > 0 && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            latch.await(25, TimeUnit.MILLISECONDS)
        }
        assertEquals("FrameMetricsLogger export callback timed out", 0L, latch.count)
        assertTrue("FrameMetricsLogger export must succeed even when local dir has newer timestamps", saved.get())
        assertFalse(FrameMetricsLogger.isExporting)
    }
}
