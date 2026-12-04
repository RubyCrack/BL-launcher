package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.app.Application
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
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

            DiagnosticSessionRecovery.recoverStoredSessions(context, snapshot) {}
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

            val summary = DiagnosticSessionRecovery.retryPendingExports(context, logDir) {}
            assertTrue(summary, summary.contains("1 registro CAN exportado y verificado"))
            assertTrue(interrupted.readText().contains(DiagnosticSessionMarkers.RECOVERY_EXPORTED))
            verify(atLeast = 1) { DiagnosticLogStorage.deleteCheckpointCopies(any(), any(), any()) }
        } finally {
            DiagnosticLogStorage.unpin(pinnedLive)
        }
    }
}
