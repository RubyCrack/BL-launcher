package com.ruben.launcherruby.ui.settings

import android.content.ActivityNotFoundException
import android.net.Uri
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.canbus.diagnostics.DiagnosticLogStorage
import com.ruben.launcherruby.ui.common.AlertUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Owns OBD trace export, including document-picker handoff and bounded saved state. */
internal class SettingsObdExportController(
    private val activity: AppCompatActivity,
    private val ioDispatcher: CoroutineDispatcher,
    private val launchCreateDocument: (String) -> Unit
) {
    private var pendingTrace: String? = null
    private var pickerPending = false
    private var pickerJob: Job? = null
    private var exportJob: Job? = null

    fun pendingTrace(): String? = pendingTrace?.let { raw ->
        if (raw.length <= MAX_BUNDLE_TRACE_CHARS) return@let raw
        val split = raw.lastIndexOf("\n$DIAGNOSTIC_SUMMARY_PREFIX")
        if (split >= 0) composeDiagnostic(raw.substring(0, split + 1), raw.substring(split + 1))
        else composeDiagnostic(raw, "")
    }

    fun pickerPending(): Boolean = pickerPending

    fun restorePendingTrace(trace: String?, pickerPending: Boolean = false) {
        pendingTrace = trace?.takeIf { it.length <= MAX_BUNDLE_TRACE_CHARS }
        if (pickerPending && pendingTrace != null) scheduleDocumentPicker()
    }

    fun export(trace: String) {
        if (pendingTrace != null || exportJob?.isActive == true) return
        val appContext = activity.applicationContext
        if (DiagnosticLogStorage.preferredTreeUri(appContext) == null) {
            chooseDocument(trace)
            return
        }

        exportJob = runExport(
            work = { DiagnosticLogStorage.exportObdTrace(appContext, trace) },
            onComplete = { result ->
                if (result?.success == true) AlertUtils.show(activity, result.message)
                else chooseDocument(trace)
            }
        )
    }

    fun onDocumentCreated(uri: Uri?) {
        val snapshot = pendingTrace
        pendingTrace = null
        if (uri == null) return
        if (snapshot == null) {
            AlertUtils.show(activity, activity.getString(R.string.settings_obd_export_failed))
            return
        }
        val appContext = activity.applicationContext
        exportJob = runExport(
            work = { DiagnosticLogStorage.exportObdTraceToUri(appContext, uri, snapshot) },
            onComplete = { ok ->
                val messageRes = if (ok == true) R.string.settings_obd_exported else R.string.settings_obd_export_failed
                AlertUtils.show(activity, activity.getString(messageRes))
            }
        )
    }

    private fun <T> runExport(work: () -> T, onComplete: (T?) -> Unit): Job =
        activity.lifecycleScope.launch {
            val result = try {
                withTimeout(EXPORT_TIMEOUT_MS) { withContext(ioDispatcher) { work() } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("SettingsObdExport", "OBD export failed", error)
                null
            }
            if (!activity.isFinishing && !activity.isDestroyed) {
                onComplete(result)
            }
        }

    private fun chooseDocument(trace: String) {
        if (pendingTrace != null) return
        pendingTrace = trace
        scheduleDocumentPicker()
    }

    private fun scheduleDocumentPicker() {
        pickerJob?.cancel()
        pickerPending = true
        pickerJob = activity.lifecycleScope.launch {
            activity.lifecycle.withStarted {
                pickerPending = false
                try {
                    launchCreateDocument("bl-obd-${System.currentTimeMillis()}.txt")
                } catch (_: ActivityNotFoundException) {
                    clearPendingWithError()
                } catch (_: SecurityException) {
                    clearPendingWithError()
                }
            }
        }
    }

    private fun clearPendingWithError() {
        pendingTrace = null
        AlertUtils.show(activity, activity.getString(R.string.settings_obd_export_failed))
    }

    companion object {
        private const val MAX_BUNDLE_TRACE_CHARS = 64 * 1024
        private const val EXPORT_TIMEOUT_MS = 10_000L
        private const val DIAGNOSTIC_SUMMARY_PREFIX = "BL OBD diagnostic utc="

        internal fun joinDiagnostic(trace: String, summary: String): String =
            if (summary.isEmpty() || trace.isEmpty() || trace.endsWith('\n')) trace + summary
            else "$trace\n$summary"

        // Keep the full summary when possible; never exceed the Bundle limit (64K UTF-16 chars).
        fun composeDiagnostic(trace: String, summary: String): String {
            val combined = joinDiagnostic(trace, summary)
            if (combined.length <= MAX_BUNDLE_TRACE_CHARS) return combined
            val marker = "BL OBD adapter probe; head omitted\n"
            if (marker.length + summary.length > MAX_BUNDLE_TRACE_CHARS) {
                return (marker + summary).take(MAX_BUNDLE_TRACE_CHARS)
            }
            val available = (MAX_BUNDLE_TRACE_CHARS - marker.length - summary.length).coerceAtLeast(0)
            val tail = trace.takeLast(available).substringAfter('\n', "")
            return marker + joinDiagnostic(tail, summary)
        }
    }
}
