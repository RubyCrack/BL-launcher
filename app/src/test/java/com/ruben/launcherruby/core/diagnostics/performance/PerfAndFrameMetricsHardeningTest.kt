package com.ruben.launcherruby.core.diagnostics.performance

import android.Manifest
import android.app.Application
import android.content.Context
import android.view.WindowManager
import android.os.Looper
import android.view.FrameMetrics
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticExportDestination
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticExportResult
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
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
    fun fpsStartPreservesPublishedHomeSectionAndUsesDisplayBudgetInExport() {
        val app = RuntimeEnvironment.getApplication()
        val context = mockk<Context>()
        val wm = mockk<WindowManager>(relaxed = true)
        every { context.getSystemService(Context.WINDOW_SERVICE) } returns wm
        @Suppress("DEPRECATION")
        every { wm.defaultDisplay.refreshRate } returns 30f
        FrameMetricsLogger.setSection("classic")
        FrameMetricsLogger.start(context)
        val id = FrameMetricsLogger.activeRecordingId
        try {
            val frames = FrameMetricsLogger.activeFrames!!
            frames.record("Home", FrameMetricsLogger.section, 1, 25_000_000, 0, -1, 1_000_000)
            val section = frames.snapshot().sections.single()
            assertEquals("Home:classic", section.section)
            assertEquals(0L, section.jankFrames)
        } finally {
            val finished = CountDownLatch(1)
            FrameMetricsLogger.stop(app) { finished.countDown() }
            awaitExport(finished)
            FrameMetricsLogger.setSection("dashboard")
        }
        val report = File(app.filesDir, "frame_logs/frames_$id.txt").readText()
        assertTrue(report.contains("budget=33.33ms"))
        assertTrue(report.lineSequence().single { it.startsWith("Home:classic") }.endsWith("n/a"))
    }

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
        assertEquals("Idle attachFrames must not register a listener when diagnostics are off", 0, listeners.size)
        val app = RuntimeEnvironment.getApplication()
        FrameMetricsLogger.start(app)
        val session = PerfProbe.startSettingsResourceMonitoring(60f)
        try {
            PerfProbe.attachFrames(activity, "Home")
            assertEquals("Repeated attachFrames on same Window must not stack listeners", 1, listeners.size)
            val metrics = mockk<FrameMetrics>(relaxed = true)
            every { metrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns 20_000_000L
            every { metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) } returns 2_000_000L
            every { metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) } returns 1_000_000L
            listeners.single().onFrameMetricsAvailable(window, metrics, 0)
            verify(exactly = 1) { metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) }
            verify(exactly = 1) { metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) }
            assertEquals(3.0, PerfProbe.settingsResourceFrameStats()!!.avgGpuMs, 0.0)
            assertEquals(3.0, FrameMetricsLogger.activeFrames!!.snapshot().total!!.avgGpuMs, 0.0)
        } finally {
            PerfProbe.stopSettingsResourceMonitoring(session)
            val finished = CountDownLatch(1)
            FrameMetricsLogger.stop(app) { finished.countDown() }
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            awaitExport(finished)
        }
        assertEquals(1, removed.size)
    }

    @Test
    fun startupFramesStopAfterSettlingAndOldListenersCannotFeedLaterSessions() {
        val activity = mockk<ComponentActivity>(relaxed = true)
        val lifecycle = LifecycleRegistry.createUnsafe(activity)
        val window = mockk<Window>(relaxed = true)
        val listeners = mutableListOf<Window.OnFrameMetricsAvailableListener>()
        val removed = mutableListOf<Window.OnFrameMetricsAvailableListener>()
        val decor = View(RuntimeEnvironment.getApplication())
        every { activity.lifecycle } returns lifecycle
        every { activity.window } returns window
        every { activity.intent } returns null
        every { window.decorView } returns decor
        every { window.addOnFrameMetricsAvailableListener(capture(listeners), any()) } just Runs
        every { window.removeOnFrameMetricsAvailableListener(capture(removed)) } just Runs
        val metrics = mockk<FrameMetrics>(relaxed = true)
        every { metrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns 20_000_000L

        PerfProbe.startupMilestone(StartupMilestone.HOME_STARTED)
        PerfProbe.attachFrames(activity, "Home")
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        PerfProbe.startupMilestone(StartupMilestone.POST_FRAME_WORK_READY)
        PerfProbe.startupMilestone(StartupMilestone.DEFERRED_CLIENTS_READY)
        val startup = listeners.single()
        startup.onFrameMetricsAvailable(window, metrics, 0)
        assertEquals(listOf(startup), removed)
        assertTrue(PerfProbe.startupTimelineLines().contains("firstFrameSource=exact"))

        val session = PerfProbe.startSettingsResourceMonitoring(60f)
        try {
            startup.onFrameMetricsAvailable(window, metrics, 0)
            listeners.last().onFrameMetricsAvailable(window, metrics, 0)
            assertEquals(1L, PerfProbe.settingsResourceFrameStats()?.frameCount)
            assertTrue(PerfProbe.startupFrameSummaryLines().single().startsWith("total=1 "))
        } finally {
            PerfProbe.stopSettingsResourceMonitoring(session)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        assertEquals(listeners, removed)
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

        awaitExport(latch)
        assertTrue("FrameMetricsLogger export must succeed even when local dir has newer timestamps", saved.get())
        assertFalse(FrameMetricsLogger.isExporting)
    }

    @Test
    fun frameMetricsStartIsRejectedWhileExporting() {
        val app = RuntimeEnvironment.getApplication()
        val exportStarted = CountDownLatch(1)
        val releaseExport = CountDownLatch(1)
        val exportFinished = CountDownLatch(1)
        mockkObject(DiagnosticLogStorage)
        try {
            every { DiagnosticLogStorage.export(any(), any()) } answers {
                exportStarted.countDown()
                assertTrue(releaseExport.await(5, TimeUnit.SECONDS))
                DiagnosticExportResult(
                    success = true,
                    verified = true,
                    destination = DiagnosticExportDestination.DOWNLOADS,
                    usedFallback = false,
                    preferredConfigured = false,
                    message = "ok"
                )
            }
            FrameMetricsLogger.start(app)
            assertTrue(FrameMetricsLogger.isActive)
            FrameMetricsLogger.stop(app) { exportFinished.countDown() }
            assertTrue(exportStarted.await(5, TimeUnit.SECONDS))
            assertTrue(FrameMetricsLogger.isExporting)
            assertFalse(FrameMetricsLogger.isActive)

            FrameMetricsLogger.start(app)
            assertFalse("start() must be rejected while export is in progress", FrameMetricsLogger.isActive)
        } finally {
            releaseExport.countDown()
            try {
                awaitExport(exportFinished)
                assertFalse(FrameMetricsLogger.isExporting)
            } finally {
                unmockkObject(DiagnosticLogStorage)
            }
        }
    }

    private fun awaitExport(latch: CountDownLatch) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (latch.count > 0 && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            latch.await(25, TimeUnit.MILLISECONDS)
        }
        assertEquals("FrameMetricsLogger export callback timed out", 0L, latch.count)
    }

    @Test
    fun frameMetricsExportFailureResetsExportingAndInvokesOnResultFalse() {
        val app = RuntimeEnvironment.getApplication()
        val latch = CountDownLatch(1)
        var result: Boolean? = null
        mockkObject(DiagnosticLogStorage)
        try {
            every { DiagnosticLogStorage.export(any(), any()) } throws AssertionError("simulated export failure")
            FrameMetricsLogger.start(app)
            assertTrue(FrameMetricsLogger.isActive)
            FrameMetricsLogger.stop(app) { saved ->
                result = saved
                latch.countDown()
            }
            awaitExport(latch)
            assertEquals(false, result)
            assertFalse(FrameMetricsLogger.isExporting)
        } finally {
            unmockkObject(DiagnosticLogStorage)
        }
    }
}
