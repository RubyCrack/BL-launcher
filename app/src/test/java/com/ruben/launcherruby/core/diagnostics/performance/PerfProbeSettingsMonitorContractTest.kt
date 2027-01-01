package com.ruben.launcherruby.core.diagnostics.performance

import android.app.Application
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PerfProbeSettingsMonitorContractTest {

    @Test
    fun settingsResourceMonitoringReceivesSingleWindowListenerResetsPerSessionAndIgnoresStaleStops() {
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

        val metrics = mockk<FrameMetrics>(relaxed = true)
        every { metrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns 20_000_000L
        every { metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) } returns 3_000_000L
        every { metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) } returns 1_000_000L

        PerfProbe.attachFrames(activity, "Settings")
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        assertEquals("PerfProbe must not attach a FrameMetrics listener when idle", 0, listeners.size)

        val first = PerfProbe.startSettingsResourceMonitoring(60f)
        assertEquals("PerfProbe must attach a single FrameMetrics listener once monitoring starts", 1, listeners.size)
        val listener = listeners.single()
        var second = first
        try {
            listener.onFrameMetricsAvailable(window, metrics, 0)
            assertEquals(1L, PerfProbe.settingsResourceFrameStats()?.frameCount)

            second = PerfProbe.startSettingsResourceMonitoring(60f)
            assertNotEquals(first, second)
            assertNull(PerfProbe.settingsResourceFrameStats())

            PerfProbe.stopSettingsResourceMonitoring(first)
            every { metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) } returns -1L
            listener.onFrameMetricsAvailable(window, metrics, 0)
            assertEquals(
                "Stale session token must not stop window listener delivery for newer session",
                1L,
                PerfProbe.settingsResourceFrameStats()?.frameCount
            )

            assertTrue(PerfProbe.settingsResourceFrameStats()!!.avgGpuMs.isNaN())
            every { metrics.getMetric(FrameMetrics.TOTAL_DURATION) } answers {
                second = PerfProbe.startSettingsResourceMonitoring(60f)
                20_000_000L
            }
            listener.onFrameMetricsAvailable(window, metrics, 0)
            assertNull("Callback that started before the session switch", PerfProbe.settingsResourceFrameStats())
            every { metrics.getMetric(FrameMetrics.TOTAL_DURATION) } returns 20_000_000L
            listener.onFrameMetricsAvailable(window, metrics, 0)
            PerfProbe.stopSettingsResourceMonitoring(second)
            listener.onFrameMetricsAvailable(window, metrics, 0)
            assertEquals(1L, PerfProbe.settingsResourceFrameStats()?.frameCount)
        } finally {
            PerfProbe.stopSettingsResourceMonitoring(second)
            lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        assertEquals(listOf(listener), removed)
    }
}
