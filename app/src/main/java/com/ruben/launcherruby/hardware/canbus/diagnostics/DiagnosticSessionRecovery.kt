package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Owns CAN session startup recovery, manual pending-export retries, and recovery markers. */
internal object DiagnosticSessionRecovery {
    private const val RETRY_PREFS = "canbus_export_recovery"
    // Keep capped manual retry batches moving even when every destination attempt fails.
    private const val RETRY_CURSOR = "manual_export_retry_cursor"
    private val LINE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US)

    fun snapshotSessionFiles(logDir: File): List<File> {
        if (!logDir.isDirectory) return emptyList()
        return listSessionFiles(logDir)
            .filterNot(DiagnosticLogStorage::isPinned)
            .sortedBy { it.lastModified() }
    }

    fun recoverStoredSessions(
        context: Context,
        files: List<File>,
        protectionCache: MutableMap<String, Boolean>? = null
    ) {
        var generalRetryAvailable = true
        val preferred by lazy(LazyThreadSafetyMode.NONE) { DiagnosticLogStorage.preferredTreeStatus(context) }
        files.forEach { file ->
            if (DiagnosticLogStorage.isPinned(file)) return@forEach
            DiagnosticLogStorage.withPinnedSource(file) {
                val disposition = classify(file) ?: return@withPinnedSource
                val changed = when {
                    disposition.needsInterruptionRecovery -> recoverInterruptedFile(context, file)
                    disposition.needsExportRetry && generalRetryAvailable -> {
                        generalRetryAvailable = false
                        retryFinalExport(context, file, disposition.pendingExportAttempt ?: 0)
                    }
                    disposition.needsPreferredRetry ->
                        preferred?.takeIf { it.available }?.let { retryPreferredExport(context, file, it) } ?: false
                    else -> false
                }
                // A verified Downloads fallback can still require a preferred-folder retry.
                protectionCache?.put(file.name, if (changed) classify(file)?.protectsLocalCopy ?: true
                    else disposition.protectsLocalCopy)
            }
        }
    }

    fun retryPendingExports(context: Context, logDir: File): String {
        val files = listSessionFiles(logDir).filterNot(DiagnosticLogStorage::isPinned)
        var attempted = 0
        var verified = 0
        val unreadableFiles = hashSetOf<String>()
        val filesByName = files.associateBy { it.name }
        val dispositions = HashMap<String, DiagnosticSessionDisposition>(files.size)
        val preferred by lazy(LazyThreadSafetyMode.NONE) { DiagnosticLogStorage.preferredTreeStatus(context) }
        val retryCandidates = files.map { file ->
            val disposition = classify(file)
            if (disposition == null) {
                unreadableFiles.add(file.name)
                DiagnosticLogFile(name = file.name, modifiedAt = file.lastModified())
            } else {
                dispositions[file.name] = disposition
                val attempt = when {
                    disposition.needsManualExportRetry -> disposition.pendingExportAttempt
                    disposition.needsInterruptionRecovery -> 0
                    disposition.needsPreferredRetry && preferred?.available == true -> 0
                    else -> null
                }
                DiagnosticLogFile(
                    name = file.name,
                    modifiedAt = file.lastModified(),
                    pendingExportAttempt = attempt
                )
            }
        }
        val retryCursor = context.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE)
        val lastVisitedFile = retryCursor.getString(RETRY_CURSOR, null)

        selectDiagnosticManualExportRetryCandidates(
            retryCandidates,
            DiagnosticLogStorage.MAX_LOG_FILES,
            afterName = lastVisitedFile
        ).forEach { candidate ->
            val file = filesByName[candidate.name] ?: return@forEach
            val before = dispositions[file.name] ?: return@forEach
            val retryPreferred = before.needsPreferredRetry && preferred?.available == true
            if (!before.needsManualExportRetry && !before.needsInterruptionRecovery && !retryPreferred) return@forEach
            if (DiagnosticLogStorage.isPinned(file)) return@forEach

            DiagnosticLogStorage.withPinnedSource(file) {
                attempted++
                val succeeded = when {
                    before.needsInterruptionRecovery -> recoverInterruptedFile(context, file)
                    before.needsManualExportRetry -> retryFinalExport(context, file, before.pendingExportAttempt ?: 0)
                    else -> retryPreferredExport(context, file, requireNotNull(preferred))
                }
                val after = classify(file)
                if (after == null) {
                    unreadableFiles.add(file.name)
                    dispositions.remove(file.name)
                } else {
                    unreadableFiles.remove(file.name)
                    dispositions[file.name] = after
                    val stillPending = after.needsManualExportRetry || after.needsInterruptionRecovery ||
                        (after.needsPreferredRetry && preferred?.available == true)
                    if (succeeded || !stillPending) verified++
                }
            }
            retryCursor.edit().putString(RETRY_CURSOR, candidate.name).apply()
        }

        val remaining = dispositions.values.count {
            it.needsManualExportRetry || it.needsInterruptionRecovery || it.needsPreferredRetry
        }
        return formatRetrySummary(attempted, verified, remaining, unreadableFiles.size)
    }

    fun publishStoppedSession(context: Context?, source: File?): DiagnosticExportResult {
        val result = if (context != null && source != null) {
            exportToDestination(context, source)
        } else {
            DiagnosticExportResult(
                success = false, verified = false,
                destination = DiagnosticExportDestination.DOWNLOADS,
                usedFallback = false, preferredConfigured = false,
                message = "No se encontró el archivo de sesión"
            )
        }
        if (source != null) {
            if (context != null && result.success && result.verified) {
                finalizeVerifiedExport(context, source, result)
            } else {
                appendRecoveryEvent(source, "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=0")
            }
        }
        return result
    }

    private fun finalizeVerifiedExport(
        context: Context,
        source: File,
        result: DiagnosticExportResult,
        recoveryMarker: String? = null,
        cleanCheckpoint: Boolean = true
    ): Boolean {
        if (!result.success || !result.verified) return false
        // Persist fallback routing before clearing the general retry, including after a power cut.
        if (!appendExportRoutingMarker(source, result)) return false
        if (recoveryMarker != null && !appendRecoveryEvent(source, recoveryMarker)) return false
        if (!appendRecoveryEvent(source, DiagnosticSessionMarkers.EXPORT_RETRY_SUCCEEDED)) return false
        if (cleanCheckpoint) DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(source.name), result)
        return true
    }

    fun appendRecoveryEvent(file: File, event: String): Boolean = runCatching {
        val line = "${LocalDateTime.now().format(LINE_DATE_FORMAT)} +recovery $event\n"
        FileOutputStream(file, true).use { stream ->
            stream.write(line.toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()
        }
        true
    }.getOrDefault(false)

    fun exportToDestination(
        context: Context,
        source: File,
        preferred: DiagnosticLogStorage.TreeDestinationStatus? = DiagnosticLogStorage.preferredTreeStatus(context),
        writeEvent: ((String) -> Unit)? = null
    ): DiagnosticExportResult {
        if (preferred != null && !preferred.available) {
            val reason = preferred.reason ?: "destino no accesible"
            val event = "EXPORT_DESTINATION_INVALID label=${preferred.label} reason=${reason.replace(' ', '_')} fallback=downloads"
            if (writeEvent != null) writeEvent(event) else appendRecoveryEvent(source, event)
        }
        return DiagnosticLogStorage.export(context, source, preferred)
    }

    private fun listSessionFiles(logDir: File): List<File> =
        logDir.listFiles { file ->
            file.isFile && (file.name.startsWith("canbus_") || file.name.startsWith("obd_")) &&
                file.name.endsWith(".txt") && !file.name.endsWith("_autosave.txt")
        }?.toList().orEmpty()

    private fun classify(file: File): DiagnosticSessionDisposition? =
        runCatching { file.useLines { lines -> classifyDiagnosticSession(lines) } }.getOrNull()

    private fun recoverInterruptedFile(context: Context, file: File): Boolean {
        if (!appendRecoveryEvent(file, "SESSION_RECOVERED_AFTER_INTERRUPTION")) return false
        val result = exportToDestination(context, file)
        val recoveryMarker = "${DiagnosticSessionMarkers.RECOVERY_EXPORTED} destination=${result.destination}"
        if (finalizeVerifiedExport(context, file, result, recoveryMarker)) return true
        if (!isMissingLegacyWritePermission(context, result)) {
            appendRecoveryEvent(file, "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=0")
        }
        return false
    }

    private fun retryPreferredExport(context: Context, file: File, preferred: DiagnosticLogStorage.TreeDestinationStatus): Boolean {
        val result = exportToDestination(context, file, preferred = preferred)
        return finalizeVerifiedExport(context, file, result, cleanCheckpoint = result.syncedToPreferred) &&
            result.syncedToPreferred
    }

    private fun retryFinalExport(
        context: Context,
        file: File,
        previousAttempt: Int
    ): Boolean {
        val result = exportToDestination(context, file)
        if (result.success && result.verified) return finalizeVerifiedExport(context, file, result)
        if (!isMissingLegacyWritePermission(context, result)) {
            appendRecoveryEvent(
                file,
                "${DiagnosticSessionMarkers.EXPORT_RETRY_PENDING} attempt=${(previousAttempt + 1).coerceAtMost(MAX_EXPORT_RETRIES)}"
            )
        }
        return false
    }

    private fun appendExportRoutingMarker(source: File, result: DiagnosticExportResult): Boolean {
        val marker = when {
            result.needsPreferredRetry -> DiagnosticSessionMarkers.PREFERRED_PENDING
            result.syncedToPreferred -> DiagnosticSessionMarkers.PREFERRED_SYNCED
            else -> return true
        }
        return appendRecoveryEvent(source, marker)
    }

    private fun isMissingLegacyWritePermission(context: Context, result: DiagnosticExportResult): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            result.destination == DiagnosticExportDestination.DOWNLOADS &&
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED

    private fun formatRetrySummary(attempted: Int, verified: Int, remaining: Int, unreadableCount: Int): String {
        if (attempted == 0) {
            return when {
                remaining == 0 && unreadableCount == 0 -> "No hay registros de diagnóstico pendientes de exportar"
                remaining == 0 && unreadableCount == 1 -> "No se pudo leer 1 registro de diagnóstico; su copia local se conserva"
                remaining == 0 -> "No se pudieron leer $unreadableCount registros de diagnóstico; las copias locales se conservan"
                else -> {
                    val unreadable = if (unreadableCount == 0) "" else "; $unreadableCount no se pudieron leer"
                    val pending = if (remaining == 1) "1 registro pendiente sigue local" else "$remaining registros pendientes siguen locales"
                    "No se reintentaron exportaciones; $pending$unreadable"
                }
            }
        }
        val unreadableMessage = when (unreadableCount) {
            0 -> ""
            1 -> "; 1 archivo no se pudo leer, su copia local se conserva"
            else -> "; $unreadableCount archivos no se pudieron leer, sus copias locales se conservan"
        }
        return if (remaining == 0) {
            (if (verified == 1) "1 registro de diagnóstico exportado y verificado" else "$verified registros de diagnóstico exportados y verificados") +
                unreadableMessage
        } else {
            val remainingMessage = if (remaining == 1) "1 registro pendiente se conserva localmente" else "$remaining registros pendientes se conservan localmente"
            "Reintento de diagnóstico: $verified de $attempted copias verificadas; $remainingMessage$unreadableMessage"
        }
    }
}
