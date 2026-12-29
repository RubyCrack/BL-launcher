package com.ruben.launcherruby.hardware.canbus.diagnostics

internal data class DiagnosticSessionDisposition(
    val needsInterruptionRecovery: Boolean,
    val pendingExportAttempt: Int?,
    val needsPreferredRetry: Boolean
) {
    val needsExportRetry: Boolean
        get() = pendingExportAttempt != null && pendingExportAttempt < MAX_EXPORT_RETRIES

    val needsManualExportRetry: Boolean
        get() = pendingExportAttempt != null && !needsInterruptionRecovery

    val protectsLocalCopy: Boolean
        get() = needsInterruptionRecovery ||
            (pendingExportAttempt != null) || needsPreferredRetry
}

internal data class DiagnosticLogFile(
    val name: String,
    val modifiedAt: Long,
    val protectFromPruning: Boolean = false,
    val id: String? = null,
    val pendingExportAttempt: Int? = null
)

internal enum class DiagnosticExportDestination {
    PREFERRED,
    DOWNLOADS
}

internal data class DiagnosticExportResult(
    val success: Boolean,
    val verified: Boolean,
    val destination: DiagnosticExportDestination,
    val usedFallback: Boolean,
    val preferredConfigured: Boolean,
    val message: String
) {
    val needsPreferredRetry: Boolean
        get() = success && verified && preferredConfigured && usedFallback

    val syncedToPreferred: Boolean
        get() = success && verified && preferredConfigured &&
            destination == DiagnosticExportDestination.PREFERRED && !usedFallback
}

internal object DiagnosticSessionMarkers {
    const val START = "SESSION_START"
    const val CLEAN_STOP = "SESSION_STOP_MANUAL"
    const val RECOVERY_EXPORTED = "SESSION_RECOVERY_EXPORTED"
    const val PREFERRED_PENDING = "EXPORT_PENDING_PREFERRED"
    const val PREFERRED_SYNCED = "EXPORT_SYNCED_PREFERRED"
    const val EXPORT_RETRY_PENDING = "EXPORT_RETRY_PENDING"
    const val EXPORT_RETRY_SUCCEEDED = "EXPORT_RETRY_SUCCEEDED"
}

private val diagnosticLinePrefix = Regex("""^\d{2}:\d{2}:\d{2}\.\d{3} \+(?:\d+ms(?: queueDelayMs=\d+)?|recovery) """)
private val retryAttemptField = Regex("""\battempt=(\S+)""")

internal fun classifyDiagnosticSession(lines: Sequence<String>): DiagnosticSessionDisposition {
    var started = false
    var completed = false
    var preferredPending = false
    var exportRetryAttempt: Int? = null

    lines.forEach { line ->
        if (!line.contains("SESSION_") && !line.contains("EXPORT_")) return@forEach
        val markerStart = diagnosticLinePrefix.find(line)?.range?.let { it.last + 1 } ?: 0
        val markerEnd = line.indexOf(' ', markerStart).takeIf { it >= 0 } ?: line.length
        when (line.substring(markerStart, markerEnd)) {
            DiagnosticSessionMarkers.START -> started = true
            DiagnosticSessionMarkers.CLEAN_STOP, DiagnosticSessionMarkers.RECOVERY_EXPORTED -> completed = true
            DiagnosticSessionMarkers.PREFERRED_PENDING -> preferredPending = true
            DiagnosticSessionMarkers.PREFERRED_SYNCED -> preferredPending = false
            DiagnosticSessionMarkers.EXPORT_RETRY_PENDING -> {
                val attempt = retryAttemptField.find(line, markerEnd)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                exportRetryAttempt = attempt.coerceAtLeast(0)
            }
            DiagnosticSessionMarkers.EXPORT_RETRY_SUCCEEDED -> exportRetryAttempt = null
        }
    }

    return DiagnosticSessionDisposition(
        needsInterruptionRecovery = started && !completed,
        pendingExportAttempt = exportRetryAttempt,
        needsPreferredRetry = started && preferredPending
    )
}

internal const val MAX_EXPORT_RETRIES = 3

internal fun autosaveNameFor(sessionName: String): String {
    val baseName = sessionName.removeSuffix(".txt").removeSuffix("_autosave")
    return "${baseName}_autosave.txt"
}

internal fun hasVerifiedByteCount(sourceBytes: Long, destinationBytes: Long?): Boolean =
    sourceBytes >= 0L && destinationBytes != null && destinationBytes == sourceBytes

internal fun isCompleteSessionExport(
    locallyFinalized: Boolean,
    result: DiagnosticExportResult
): Boolean = locallyFinalized && result.success && result.verified

internal fun selectDiagnosticFilesToDelete(
    files: List<DiagnosticLogFile>,
    completedLimit: Int,
    autosaveLimit: Int
): List<DiagnosticLogFile> {
    val (autosaves, completed) = files.partition { it.name.endsWith("_autosave.txt") }
    return selectOldestForDeletion(completed, completedLimit) +
        selectOldestForDeletion(autosaves, autosaveLimit)
}

internal fun selectDiagnosticManualExportRetryCandidates(
    files: List<DiagnosticLogFile>,
    limit: Int,
    afterName: String? = null
): List<DiagnosticLogFile> {
    val ordered = files.sortedBy { it.name }
    val cursorIndex = afterName?.let { name -> ordered.indexOfFirst { it.name == name } } ?: -1
    val rotated = if (cursorIndex < 0) ordered else ordered.drop(cursorIndex + 1) + ordered.take(cursorIndex + 1)
    return rotated.asSequence()
        .filter { it.pendingExportAttempt != null }
        .take(limit.coerceAtLeast(0))
        .toList()
}

private fun selectOldestForDeletion(
    files: List<DiagnosticLogFile>,
    limit: Int
): List<DiagnosticLogFile> {
    val deleteCount = (files.size - limit.coerceAtLeast(0)).coerceAtLeast(0)
    return files.filterNot { it.protectFromPruning }
        .sortedBy { it.modifiedAt }
        .take(deleteCount)
}
