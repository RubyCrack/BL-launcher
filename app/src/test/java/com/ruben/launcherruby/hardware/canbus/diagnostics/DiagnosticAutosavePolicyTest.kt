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
    fun `folder labels in autosave metadata cannot change recovery markers`() {
        val started = "12:00:00.100 +0ms queueDelayMs=0 SESSION_START"
        val backup = "12:00:00.200 +100ms queueDelayMs=1 AUTO_BACKUP_RESULT status=SESSION_STOP_MANUAL EXPORT_SYNCED_PREFERRED"
        val pending = "12:00:00.300 +recovery EXPORT_PENDING_PREFERRED"
        val injectedRetry = "12:00:00.400 +200ms AUTO_BACKUP_RESULT status=EXPORT_RETRY_SUCCEEDED"
        val retry = "12:00:00.500 +recovery EXPORT_RETRY_PENDING attempt=2"
        val interrupted = classifyDiagnosticSession(sequenceOf(started, pending, retry, backup, injectedRetry))
        assertTrue(interrupted.needsInterruptionRecovery)
        assertTrue(interrupted.needsPreferredRetry)
        assertEquals(2, interrupted.pendingExportAttempt)
        assertFalse(interrupted.needsManualExportRetry)
        assertTrue(interrupted.protectsLocalCopy)

        val completed = classifyDiagnosticSession(sequenceOf(
            started, "12:00:00.600 +300ms SESSION_STOP_MANUAL",
            "12:00:00.700 +recovery EXPORT_SYNCED_PREFERRED",
            "12:00:00.800 +recovery EXPORT_RETRY_SUCCEEDED"
        ))
        assertFalse(completed.protectsLocalCopy)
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
    fun `failed clean export creates a retry pending checkpoint`() {
        val disposition = classifyDiagnosticSession(sequenceOf(
            "SESSION_START", "SESSION_STOP_MANUAL", "EXPORT_RETRY_PENDING attempt=0"
        ))
        assertEquals(0, disposition.pendingExportAttempt)
        assertTrue(disposition.needsExportRetry)
    }

    @Test
    fun `clean stop retains export intent until the destination is verified`() {
        val disposition = classifyDiagnosticSession(sequenceOf(
            "SESSION_START", "EXPORT_RETRY_PENDING attempt=0", "SESSION_STOP_MANUAL"
        ))

        assertFalse(disposition.needsInterruptionRecovery)
        assertEquals(0, disposition.pendingExportAttempt)
        assertTrue(disposition.needsExportRetry)
        assertTrue(disposition.protectsLocalCopy)
    }

    @Test
    fun `verified stopped or recovered export resolves the pending intent`() {
        for (completion in listOf("SESSION_STOP_MANUAL", "SESSION_RECOVERY_EXPORTED destination=downloads")) {
            val disposition = classifyDiagnosticSession(sequenceOf(
                "SESSION_START", "EXPORT_RETRY_PENDING attempt=0", completion, "EXPORT_RETRY_SUCCEEDED"
            ))

            assertFalse(disposition.needsInterruptionRecovery)
            assertEquals(null, disposition.pendingExportAttempt)
            assertFalse(disposition.needsExportRetry)
            assertFalse(disposition.protectsLocalCopy)
        }
    }

    @Test
    fun `fallback route remains protected across general retry completion`() {
        val lines = mutableListOf("SESSION_START", "EXPORT_RETRY_PENDING attempt=0", "SESSION_STOP_MANUAL")
        assertTrue(classifyDiagnosticSession(lines.asSequence()).needsExportRetry)
        lines += "EXPORT_PENDING_PREFERRED"
        assertTrue(classifyDiagnosticSession(lines.asSequence()).needsPreferredRetry)
        lines += "EXPORT_RETRY_SUCCEEDED"
        val completedFallback = classifyDiagnosticSession(lines.asSequence())
        assertFalse(completedFallback.needsExportRetry)
        assertTrue(completedFallback.needsPreferredRetry)
        assertTrue(completedFallback.protectsLocalCopy)
        lines += "EXPORT_SYNCED_PREFERRED"
        assertFalse(classifyDiagnosticSession(lines.asSequence()).protectsLocalCopy)
    }

    @Test
    fun `retry attempt parser normalizes malformed and negative values`() {
        assertEquals(0, classifyDiagnosticSession(sequenceOf("SESSION_START", "EXPORT_RETRY_PENDING")).pendingExportAttempt)
        assertEquals(0, classifyDiagnosticSession(sequenceOf("SESSION_START", "EXPORT_RETRY_PENDING attempt=nope")).pendingExportAttempt)
        assertEquals(0, classifyDiagnosticSession(sequenceOf("SESSION_START", "EXPORT_RETRY_PENDING attempt=-2")).pendingExportAttempt)
        assertEquals(3, classifyDiagnosticSession(sequenceOf("SESSION_START", "EXPORT_RETRY_PENDING attempt=3")).pendingExportAttempt)
    }

    @Test
    fun `successful retry clears pending and exhausted retry remains protected`() {
        val cleared = classifyDiagnosticSession(sequenceOf(
            "SESSION_START", "EXPORT_RETRY_PENDING attempt=2", "EXPORT_RETRY_SUCCEEDED"
        ))
        val exhausted = classifyDiagnosticSession(sequenceOf(
            "SESSION_START", "SESSION_STOP_MANUAL", "EXPORT_RETRY_PENDING attempt=3"
        ))
        assertEquals(null, cleared.pendingExportAttempt)
        assertFalse(exhausted.needsExportRetry)
        assertTrue(exhausted.needsManualExportRetry)
        assertTrue(exhausted.protectsLocalCopy)
    }

    @Test
    fun `manual retry filters resolved files and advances its cursor between batches`() {
        val files = listOf(
            DiagnosticLogFile("canbus_a_resolved.txt", modifiedAt = 0L),
            DiagnosticLogFile("canbus_b_exhausted.txt", modifiedAt = 1L, pendingExportAttempt = 3),
            DiagnosticLogFile("canbus_c_pending.txt", modifiedAt = 2L, pendingExportAttempt = 1),
            DiagnosticLogFile("canbus_d_pending.txt", modifiedAt = 3L, pendingExportAttempt = 3)
        )

        val firstBatch = selectDiagnosticManualExportRetryCandidates(files, limit = 1)
        val secondBatch = selectDiagnosticManualExportRetryCandidates(
            files, limit = 1, afterName = firstBatch.single().name
        )
        val thirdBatch = selectDiagnosticManualExportRetryCandidates(
            files, limit = 1, afterName = secondBatch.single().name
        )
        val wrappedBatch = selectDiagnosticManualExportRetryCandidates(
            files, limit = 1, afterName = thirdBatch.single().name
        )

        assertEquals("canbus_b_exhausted.txt", firstBatch.single().name)
        assertEquals("canbus_c_pending.txt", secondBatch.single().name)
        assertEquals("canbus_d_pending.txt", thirdBatch.single().name)
        assertEquals("canbus_b_exhausted.txt", wrappedBatch.single().name)
    }

    @Test
    fun `general success clears only general retry while preferred remains pending`() {
        val disposition = classifyDiagnosticSession(sequenceOf(
            "SESSION_START",
            "EXPORT_RETRY_PENDING attempt=2",
            "EXPORT_PENDING_PREFERRED",
            "EXPORT_RETRY_SUCCEEDED"
        ))

        assertEquals(null, disposition.pendingExportAttempt)
        assertTrue(disposition.needsPreferredRetry)
        assertTrue(disposition.protectsLocalCopy)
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
    fun `protected journeys are never pruned when they exceed the quota`() {
        val files = (0 until 97).map { index ->
            DiagnosticLogFile("canbus_$index.txt", modifiedAt = index.toLong(), protectFromPruning = true)
        }

        assertTrue(selectDiagnosticFilesToDelete(files, completedLimit = 96, autosaveLimit = 12).isEmpty())
    }

    @Test
    fun `ordinary journeys are pruned to the quota without deleting protected journeys`() {
        val files = listOf(
            DiagnosticLogFile("canbus_pending_old.txt", modifiedAt = 0L, protectFromPruning = true),
            DiagnosticLogFile("canbus_complete_old.txt", modifiedAt = 1L),
            DiagnosticLogFile("canbus_pending_new.txt", modifiedAt = 2L, protectFromPruning = true),
            DiagnosticLogFile("canbus_complete_middle.txt", modifiedAt = 3L),
            DiagnosticLogFile("canbus_complete_new.txt", modifiedAt = 4L)
        )

        val deleted = selectDiagnosticFilesToDelete(files, completedLimit = 3, autosaveLimit = 12)

        assertEquals(listOf("canbus_complete_old.txt", "canbus_complete_middle.txt"), deleted.map { it.name })
    }

    @Test
    fun `ordinary journeys cannot accumulate behind a saturated protected quota`() {
        val files = (0 until 97).map { index ->
            DiagnosticLogFile("canbus_pending_$index.txt", modifiedAt = index.toLong(), protectFromPruning = true)
        } + DiagnosticLogFile("canbus_complete.txt", modifiedAt = 100L)

        val deleted = selectDiagnosticFilesToDelete(files, completedLimit = 96, autosaveLimit = 12)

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
