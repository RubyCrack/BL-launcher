package com.ruben.launcherruby.ui.settings

import android.content.ActivityNotFoundException
import android.net.Uri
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

/** Owns OBD trace export, including document-picker handoff and bounded saved state. */
internal class SettingsObdExportController(
    private val activity: AppCompatActivity,
    private val ioDispatcher: CoroutineDispatcher,
    private val launchCreateDocument: (String) -> Unit
) {
    private var pendingTrace: String? = null
    private var pickerPending = false
    private var exportJob: Job? = null

    fun pendingTrace(): String? = pendingTrace?.takeIf { it.length <= MAX_BUNDLE_TRACE_CHARS }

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
        if (uri == null || snapshot == null) return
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
                withContext(ioDispatcher) { work() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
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
        pickerPending = true
        activity.lifecycleScope.launch {
            activity.lifecycle.withStarted {
                pickerPending = false
                try {
                    launchCreateDocument("bl-obd-${System.currentTimeMillis()}.txt")
                } catch (_: ActivityNotFoundException) {
                    pendingTrace = null
                    AlertUtils.show(activity, activity.getString(R.string.settings_obd_export_failed))
                }
            }
        }
    }

    private companion object {
        const val MAX_BUNDLE_TRACE_CHARS = 64 * 1024
    }
}
