package com.ruben.launcherruby.hardware.canbus.diagnostics

internal data class DiagnosticSessionDisposition(
    val needsInterruptionRecovery: Boolean,
    val pendingExportAttempt: Int?,
    val needsPreferredRetry: Boolean
) {
    val needsExportRetry: Boolean
        get() = pendingExportAttempt != null && pendingExportAttempt < MAX_EXPORT_RETRIES

    val protectsLocalCopy: Boolean
        get() = needsInterruptionRecovery ||
            (pendingExportAttempt != null) || needsPreferredRetry
}

internal data class DiagnosticLogFile(
    val name: String,
    val modifiedAt: Long,
    val protectFromPruning: Boolean = false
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

internal fun classifyDiagnosticSession(lines: Sequence<String>): DiagnosticSessionDisposition {
    var started = false
    var completed = false
    var preferredPending = false
    var exportRetryAttempt: Int? = null

    lines.forEach { line ->
        when {
            line.contains(DiagnosticSessionMarkers.START) -> started = true
            line.contains(DiagnosticSessionMarkers.CLEAN_STOP) ||
                line.contains(DiagnosticSessionMarkers.RECOVERY_EXPORTED) -> completed = true
            line.contains(DiagnosticSessionMarkers.PREFERRED_PENDING) -> preferredPending = true
            line.contains(DiagnosticSessionMarkers.PREFERRED_SYNCED) -> preferredPending = false
            line.contains(DiagnosticSessionMarkers.EXPORT_RETRY_PENDING) -> {
                val raw = Regex("\\bEXPORT_RETRY_PENDING(?:\\s+attempt=([^\\s]+))?").find(line)
                    ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                exportRetryAttempt = raw.coerceAtLeast(0)
            }
            line.contains(DiagnosticSessionMarkers.EXPORT_RETRY_SUCCEEDED) -> exportRetryAttempt = null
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

private fun selectOldestForDeletion(
    files: List<DiagnosticLogFile>,
    limit: Int
): List<DiagnosticLogFile> {
    val deleteCount = (files.size - limit.coerceAtLeast(0)).coerceAtLeast(0)
    return files.sortedWith(
        compareBy<DiagnosticLogFile> { it.protectFromPruning }
            .thenBy { it.modifiedAt }
    ).take(deleteCount)
}
