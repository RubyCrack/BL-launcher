package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSource
import java.lang.ref.WeakReference

internal object DiagnosticRecordingDialog {
    private var activeDialog: WeakReference<AlertDialog>? = null

    fun show(context: Context, recordingContext: Context = context, stop: () -> Unit) {
        if (!canShow(context)) return
        val status = DiagnosticRecordingState.current()
        if (status.busy) {
            AlertUtils.show(context, context.getString(R.string.recording_busy))
            return
        }
        val active = status.activeLabel
        if (active != null) {
            showTracked(
                context,
                LauncherDialogBuilder(context)
                    .setTitle(R.string.recording_title)
                    .setMessage(context.getString(R.string.recording_active, active))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.recording_stop_save) { _, _ -> stop() }
            )
            return
        }

        val obdAvailable = CombinedDiagnosticRecording.obdAvailable(recordingContext)
        val sources = DiagnosticSource.entries
        val checked = BooleanArray(sources.size)
        val builder = LauncherDialogBuilder(context) { shown ->
            setButtonEnabled(shown.getButton(AlertDialog.BUTTON_POSITIVE), checked.any { it })
        }
            .setTitle(R.string.recording_title)
            .setMultiChoiceItems(sources.map {
                if (it == DiagnosticSource.OBD && !obdAvailable) context.getString(R.string.recording_configure_obd)
                else it.label
            }.toTypedArray(), checked) { dialogs, index, enabled ->
                val selection = dialogs as AlertDialog
                if (sources[index] == DiagnosticSource.OBD && !obdAvailable) {
                    selection.listView.setItemChecked(index, false)
                    checked[index] = false
                } else {
                    checked[index] = enabled
                }
                setButtonEnabled(selection.getButton(AlertDialog.BUTTON_POSITIVE), checked.any { it })
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.recording_continue) { _, _ ->
                val selected = sources.filterIndexed { index, _ -> checked[index] }.toSet()
                if (selected.isNotEmpty()) confirm(context, recordingContext, selected)
            }
        showTracked(context, builder)
    }

    fun confirmFps(context: Context, onStart: () -> Unit) {
        if (!canShow(context)) return
        val conflict = recordingConflictMessage(context)
        if (conflict != null) {
            AlertUtils.show(context, conflict)
            return
        }
        showTracked(
            context,
            LauncherDialogBuilder(context)
                .setTitle(R.string.recording_title)
                .setMessage(R.string.recording_fps_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.recording_start) { _, _ ->
                    val lateConflict = recordingConflictMessage(context)
                    if (lateConflict != null) {
                        AlertUtils.show(context, lateConflict)
                        return@setPositiveButton
                    }
                    onStart()
                }
        )
    }

    private fun recordingConflictMessage(context: Context): String? {
        val status = DiagnosticRecordingState.current()
        if (status.busy) return context.getString(R.string.recording_busy)
        val active = status.activeLabel
        if (active != null) return context.getString(R.string.recording_active, active)
        if (status.canAccepting) return context.getString(R.string.recording_busy)
        return null
    }

    private fun confirm(context: Context, recordingContext: Context, sources: Set<DiagnosticSource>) {
        if (!canShow(context)) return
        showTracked(
            context,
            LauncherDialogBuilder(context)
                .setTitle(R.string.recording_title)
                .setMessage(context.getString(R.string.recording_confirm, label(sources)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.recording_start) { _, _ -> CombinedDiagnosticRecording.start(recordingContext, sources) }
        )
    }

    private fun setButtonEnabled(button: Button?, enabled: Boolean) {
        button ?: return
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.45f
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    private tailrec fun Context.findLifecycleOwner(): LifecycleOwner? = when (this) {
        is LifecycleOwner -> this
        is ContextWrapper -> baseContext.findLifecycleOwner()
        else -> null
    }

    fun canShow(context: Context): Boolean {
        val activity = context.findActivity() ?: return false
        return !activity.isFinishing && !activity.isDestroyed
    }

    private fun showTracked(context: Context, builder: AlertDialog.Builder): AlertDialog {
        activeDialog?.get()?.takeIf { it.isShowing }?.dismiss()
        val dialog = builder.create()
        activeDialog = WeakReference(dialog)
        val owner = context.findLifecycleOwner()
        val observer = if (owner != null) {
            object : DefaultLifecycleObserver {
                override fun onPause(owner: LifecycleOwner) {
                    if (dialog.isShowing) dialog.dismiss()
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    if (dialog.isShowing) dialog.dismiss()
                }
            }.also { owner.lifecycle.addObserver(it) }
        } else null
        dialog.setOnDismissListener {
            if (owner != null && observer != null) owner.lifecycle.removeObserver(observer)
            if (activeDialog?.get() === dialog) activeDialog = null
        }
        dialog.show()
        return dialog
    }

    fun label(sources: Set<DiagnosticSource>): String = CombinedDiagnosticRecording.formatSources(sources)
}
