package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.net.Uri
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticExportDestination
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticExportResult
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsObdExportControllerTest {

    @Test
    fun expandedTraceKeepsLastRepliesAndCompleteDiagnosticWithinPickerLimit() {
        val trace = "RX 01 02 03\n".repeat(7_000) + "last reply\n"
        val summary = "Eolys · módulo CAN 601 · 0 %\nCAN 688 · P1435 [0x27]\n"
        val report = SettingsObdExportController.composeDiagnostic(trace, summary)
        assertTrue(report.length <= 64 * 1024)
        assertTrue(report.contains("head omitted"))
        assertTrue(report.endsWith("last reply\n$summary"))
    }

    @Test
    fun oversizedSingleLineTraceDropsFragmentAndKeepsSummary() {
        val trace = "X".repeat(70_000)
        val summary = "Eolys · módulo CAN 601 · 89 %\n"
        val report = SettingsObdExportController.composeDiagnostic(trace, summary)
        assertTrue(report.length <= 64 * 1024)
        assertEquals("BL OBD adapter probe; head omitted\n$summary", report)
    }

    @Test
    fun oversizedSummaryNeverExceedsBundleLimitAndMissingNewlineIsSeparated() {
        val report = SettingsObdExportController.composeDiagnostic("last line", "S".repeat(70_000))
        assertTrue(report.length <= 64 * 1024)
        val joined = SettingsObdExportController.composeDiagnostic("last line", "summary\n")
        assertEquals("last line\nsummary\n", joined)
    }

    @Before
    fun setUp() {
        mockkObject(DiagnosticLogStorage)
    }

    @After
    fun tearDown() {
        unmockkObject(DiagnosticLogStorage)
    }

    @Test
    fun fallsBackToDocumentPickerWhenNoPreferredTreeAndCompletesViaStorage() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try {
            val activity = host.get()
            every { DiagnosticLogStorage.preferredTreeUri(any()) } returns null
            every { DiagnosticLogStorage.exportObdTraceToUri(any(), any(), any()) } returns true
            val launchedNames = mutableListOf<String>()
            val controller = SettingsObdExportController(activity, Dispatchers.Main) {
                launchedNames.add(it)
            }

            controller.export("obd_trace_line")
            controller.export("second_tap_ignored")
            assertEquals(1, launchedNames.size)
            assertEquals("obd_trace_line", controller.pendingTrace())

            val uri = Uri.parse("content://example/obd.txt")
            controller.onDocumentCreated(uri)
            shadowOf(activity.mainLooper).idle()
            assertNull(controller.pendingTrace())
            verify(exactly = 1) {
                DiagnosticLogStorage.exportObdTraceToUri(any(), uri, "obd_trace_line")
            }
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun defersDocumentPickerUntilActivityStartsAndRestoresQueuedRequest() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup().pause().stop()
        val activity = host.get()
        every { DiagnosticLogStorage.preferredTreeUri(any()) } returns null
        val launchedNames = mutableListOf<String>()
        val controller = SettingsObdExportController(activity, Dispatchers.Main) { launchedNames.add(it) }
        controller.export("queued trace")
        shadowOf(activity.mainLooper).idle()
        assertEquals(0, launchedNames.size)
        assertEquals("queued trace", controller.pendingTrace())
        assertEquals(true, controller.pickerPending())

        val savedTrace = controller.pendingTrace()
        val savedPending = controller.pickerPending()
        host.destroy()
        val nextHost = Robolectric.buildActivity(AppCompatActivity::class.java)
        nextHost.get().setTheme(R.style.Theme_LauncherRuby)
        nextHost.create()
        val restored = SettingsObdExportController(nextHost.get(), Dispatchers.Main) { launchedNames.add(it) }
        restored.restorePendingTrace(savedTrace, savedPending)
        nextHost.start().resume()
        shadowOf(nextHost.get().mainLooper).idle()
        assertEquals(1, launchedNames.size)
        assertEquals(false, restored.pickerPending())
        nextHost.pause().stop().destroy()
    }

    @Test
    fun usesPreferredTreeWhenAvailableAndOmitsOversizedTraceFromBundle() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try {
            val activity = host.get()
            every { DiagnosticLogStorage.preferredTreeUri(any()) } returns Uri.parse("content://tree/logs")
            every { DiagnosticLogStorage.exportObdTrace(any(), any()) } returns DiagnosticExportResult(
                success = true,
                verified = true,
                destination = DiagnosticExportDestination.PREFERRED,
                usedFallback = false,
                preferredConfigured = true,
                message = "Exportado"
            )
            val launchedNames = mutableListOf<String>()
            val controller = SettingsObdExportController(activity, Dispatchers.Main) {
                launchedNames.add(it)
            }

            controller.export("trace")
            shadowOf(activity.mainLooper).idle()
            assertEquals(0, launchedNames.size)
            verify(exactly = 1) { DiagnosticLogStorage.exportObdTrace(any(), "trace") }

            controller.restorePendingTrace("x".repeat(70_000))
            assertNull(controller.pendingTrace())
        } finally {
            host.pause().stop().destroy()
        }
    }
}
