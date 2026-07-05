package com.ruben.launcherruby.hardware.canbus.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticAutosavePolicyTest {

    @Test
    fun `cleanly stopped session does not need interruption recovery`() {
        val disposition = classifyDiagnosticSession(
            sequenceOf("SESSION_START", "CAN_STATUS value=1", "SESSION_STOP_MANUAL")
        )

        assertFalse(disposition.needsInterruptionRecovery)
        assertFalse(disposition.needsPreferredRetry)
    }

    @Test
    fun `started session without stop needs interruption recovery`() {
        val disposition = classifyDiagnosticSession(
            sequenceOf("SESSION_START", "CAN_STATUS value=1")
        )

        assertTrue(disposition.needsInterruptionRecovery)
    }

    @Test
    fun `verified recovery is not exported as interrupted again`() {
        val disposition = classifyDiagnosticSession(
            sequenceOf(
                "SESSION_START",
                "SESSION_RECOVERED_AFTER_INTERRUPTION",
                "SESSION_RECOVERY_EXPORTED destination=downloads"
            )
        )

        assertFalse(disposition.needsInterruptionRecovery)
    }

    @Test
    fun `preferred retry remains pending until a newer sync marker`() {
        val pending = classifyDiagnosticSession(
            sequenceOf("SESSION_START", "SESSION_STOP_MANUAL", "EXPORT_PENDING_PREFERRED")
        )
        val synced = classifyDiagnosticSession(
            sequenceOf(
                "SESSION_START",
                "EXPORT_PENDING_PREFERRED",
                "EXPORT_SYNCED_PREFERRED",
                "SESSION_STOP_MANUAL"
            )
        )

        assertTrue(pending.needsPreferredRetry)
        assertFalse(synced.needsPreferredRetry)
    }

    @Test
    fun `checkpoint name is stable for the whole session`() {
        assertEquals(
            "canbus_2026-07-04_10-20-30_autosave.txt",
            autosaveNameFor("canbus_2026-07-04_10-20-30.txt")
        )
        assertEquals(
            "canbus_2026-07-04_10-20-30_autosave.txt",
            autosaveNameFor("canbus_2026-07-04_10-20-30_autosave.txt")
        )
    }

    @Test
    fun `byte verification requires an exact known destination size`() {
        assertTrue(hasVerifiedByteCount(sourceBytes = 512L, destinationBytes = 512L))
        assertFalse(hasVerifiedByteCount(sourceBytes = 512L, destinationBytes = 511L))
        assertFalse(hasVerifiedByteCount(sourceBytes = 512L, destinationBytes = null))
    }

    @Test
    fun `verified fallback remains pending for preferred synchronization`() {
        val result = DiagnosticExportResult(
            success = true,
            verified = true,
            destination = DiagnosticExportDestination.DOWNLOADS,
            usedFallback = true,
            preferredConfigured = true,
            message = "Guardado en Descargas"
        )

        assertTrue(result.needsPreferredRetry)
        assertFalse(result.syncedToPreferred)
    }

    @Test
    fun `verified preferred export completes synchronization`() {
        val result = DiagnosticExportResult(
            success = true,
            verified = true,
            destination = DiagnosticExportDestination.PREFERRED,
            usedFallback = false,
            preferredConfigured = true,
            message = "Guardado en carpeta elegida"
        )

        assertFalse(result.needsPreferredRetry)
        assertTrue(result.syncedToPreferred)
    }

    @Test
    fun `autosaves and completed journeys have independent retention quotas`() {
        val files = listOf(
            DiagnosticLogFile("canbus_old.txt", modifiedAt = 1L),
            DiagnosticLogFile("canbus_new.txt", modifiedAt = 4L),
            DiagnosticLogFile("canbus_a_autosave.txt", modifiedAt = 2L),
            DiagnosticLogFile("canbus_b_autosave.txt", modifiedAt = 3L)
        )

        val deleted = selectDiagnosticFilesToDelete(
            files = files,
            completedLimit = 2,
            autosaveLimit = 1
        )

        assertEquals(setOf("canbus_a_autosave.txt"), deleted.map { it.name }.toSet())
    }

    @Test
    fun `completed journey is pruned before an interrupted journey`() {
        val files = listOf(
            DiagnosticLogFile("canbus_interrupted.txt", modifiedAt = 1L, protectFromPruning = true),
            DiagnosticLogFile("canbus_complete.txt", modifiedAt = 2L)
        )

        val deleted = selectDiagnosticFilesToDelete(
            files = files,
            completedLimit = 1,
            autosaveLimit = 1
        )

        assertEquals(listOf("canbus_complete.txt"), deleted.map { it.name })
    }

    @Test
    fun `session export succeeds only after local close and verified destination`() {
        val verified = DiagnosticExportResult(
            success = true,
            verified = true,
            destination = DiagnosticExportDestination.PREFERRED,
            usedFallback = false,
            preferredConfigured = true,
            message = "Guardado"
        )

        assertTrue(isCompleteSessionExport(locallyFinalized = true, verified))
        assertFalse(isCompleteSessionExport(locallyFinalized = false, verified))
        assertFalse(isCompleteSessionExport(locallyFinalized = true, verified.copy(verified = false)))
    }
}
