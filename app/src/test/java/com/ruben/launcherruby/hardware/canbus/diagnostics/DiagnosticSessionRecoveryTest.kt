package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.app.Application
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticSessionRecoveryTest {

    private lateinit var logDir: File

    @Before
    fun setUp() {
        logDir = File(RuntimeEnvironment.getApplication().cacheDir, "recovery_test_${System.nanoTime()}").apply {
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        unmockkObject(DiagnosticLogStorage)
        logDir.deleteRecursively()
    }

    @Test
    fun recoverySkipsPinnedActiveSessionAndManualRetryRecoversFailedBootSession() {
        val context = RuntimeEnvironment.getApplication()
        val pinnedLive = File(logDir, "canbus_live.txt").apply { writeText("00:00:00.000 +0ms SESSION_START\n") }
        val interrupted = File(logDir, "canbus_crashed.txt").apply { writeText("00:00:00.000 +0ms SESSION_START\n") }

        DiagnosticLogStorage.pin(pinnedLive)
        try {
            val snapshot = DiagnosticSessionRecovery.snapshotSessionFiles(logDir)
            assertFalse(snapshot.any { it.name == pinnedLive.name })
            assertTrue(snapshot.any { it.name == interrupted.name })

            mockkObject(DiagnosticLogStorage)
            every { DiagnosticLogStorage.preferredTreeStatus(any()) } returns null
            every { DiagnosticLogStorage.deleteCheckpointCopies(any(), any(), any()) } returns Unit
            every { DiagnosticLogStorage.export(any(), any(), any()) } returns DiagnosticExportResult(
                success = false,
                verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = false,
                preferredConfigured = false,
                message = "Sin destino"
            )

            DiagnosticSessionRecovery.recoverStoredSessions(context, snapshot)
            assertFalse(pinnedLive.readText().contains("SESSION_RECOVERED_AFTER_INTERRUPTION"))
            assertTrue(interrupted.readText().contains("SESSION_RECOVERED_AFTER_INTERRUPTION"))

            every { DiagnosticLogStorage.export(any(), any(), any()) } returns DiagnosticExportResult(
                success = true,
                verified = true,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = false,
                preferredConfigured = false,
                message = "OK"
            )

            val summary = DiagnosticSessionRecovery.retryPendingExports(context, logDir)
            assertTrue(summary, summary.contains("1 registro de diagnóstico exportado y verificado"))
            assertTrue(interrupted.readText().contains(DiagnosticSessionMarkers.RECOVERY_EXPORTED))
            verify(atLeast = 1) { DiagnosticLogStorage.deleteCheckpointCopies(any(), any(), any()) }
        } finally {
            DiagnosticLogStorage.unpin(pinnedLive)
        }
    }

    @Test
    fun bootPruningProtectsRecoveredAndRetriedSessionsUntilUsbSync() {
        val context = RuntimeEnvironment.getApplication()
        val interrupted = File(logDir, "canbus_crash.txt").apply { writeText("SESSION_START\n") }
        val pending = File(logDir, "obd_pending.txt").apply {
            writeText("SESSION_START\nEXPORT_RETRY_PENDING attempt=0\nSESSION_STOP_MANUAL\n")
        }
        val cache = hashMapOf<String, Boolean>()
        mockkObject(DiagnosticLogStorage)
        every { DiagnosticLogStorage.preferredTreeStatus(context) } returns null
        every { DiagnosticLogStorage.export(context, any(), any()) } returns DiagnosticExportResult(
            true, true, DiagnosticExportDestination.DOWNLOADS, true, true, "USB desconectado"
        )
        every { DiagnosticLogStorage.deleteCheckpointCopies(any(), any(), any()) } returns Unit

        DiagnosticSessionRecovery.recoverStoredSessions(context, listOf(interrupted, pending), cache)

        for (file in listOf(interrupted, pending)) {
            assertTrue(file.useLines { classifyDiagnosticSession(it).needsPreferredRetry })
            assertEquals(true, cache[file.name])
        }
    }

    @Test
    fun stoppedSessionPersistsFallbackRoutingBeforeDeletingCheckpoint() {
        val context = RuntimeEnvironment.getApplication()
        val source = File(logDir, "canbus_stopped.txt").apply {
            writeText("00:00:00.000 +0ms SESSION_START\n00:00:00.100 +100ms SESSION_STOP_MANUAL\n")
        }
        val fallback = DiagnosticExportResult(
            success = true, verified = true,
            destination = DiagnosticExportDestination.DOWNLOADS,
            usedFallback = true, preferredConfigured = true, message = "OK"
        )
        mockkObject(DiagnosticLogStorage)
        every { DiagnosticLogStorage.preferredTreeStatus(context) } returns null
        every { DiagnosticLogStorage.export(context, source, any()) } returns fallback
        every { DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(source.name), fallback) } answers {
            val text = source.readText()
            val preferred = text.indexOf(DiagnosticSessionMarkers.PREFERRED_PENDING)
            assertTrue(text, preferred >= 0 && text.indexOf(DiagnosticSessionMarkers.EXPORT_RETRY_SUCCEEDED) > preferred)
        }

        assertEquals(fallback, DiagnosticSessionRecovery.publishStoppedSession(context, source))
        verify(exactly = 1) { DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(source.name), fallback) }
    }

    @Test
    fun manualRetrySyncsPreferredPendingSessionsWhenSafTreeIsAvailable() {
        val context = RuntimeEnvironment.getApplication()
        val source = File(logDir, "obd_preferred_pending.txt").apply {
            writeText(
                "00:00:00.000 +0ms SESSION_START\n" +
                    "00:00:00.100 +100ms ${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=0\n" +
                    "00:00:00.200 +200ms SESSION_STOP_MANUAL\n" +
                    "00:00:00.300 +300ms ${DiagnosticSessionMarkers.PREFERRED_PENDING}\n" +
                    "00:00:00.400 +400ms ${DiagnosticSessionMarkers.EXPORT_RETRY_SUCCEEDED}\n"
            )
        }
        val safUri = android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ALogs")
        val tree = DiagnosticLogStorage.TreeDestinationStatus(safUri, available = true, label = "USB")
        val synced = DiagnosticExportResult(
            success = true, verified = true,
            destination = DiagnosticExportDestination.PREFERRED,
            usedFallback = false, preferredConfigured = true, message = "OK"
        )
        mockkObject(DiagnosticLogStorage)
        every { DiagnosticLogStorage.preferredTreeStatus(context) } returns tree
        every { DiagnosticLogStorage.export(context, source, tree) } returns synced
        every { DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(source.name), synced) } returns Unit

        val summary = DiagnosticSessionRecovery.retryPendingExports(context, logDir)
        assertTrue(summary, summary.contains("1 registro de diagnóstico exportado y verificado"))
        assertTrue(source.readText().contains(DiagnosticSessionMarkers.PREFERRED_SYNCED))
    }
}
