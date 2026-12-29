package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.recording.CombinedDiagnosticRecording
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingState
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingStatus
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticSource
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ContrastMath
import com.ruben.launcherruby.core.theme.ThemeManager
import java.lang.ref.WeakReference

internal object DiagnosticRecordingDialog {
    private var activeDialog: WeakReference<AlertDialog>? = null

    private data class DialogThemePalette(
        val accent: Int,
        val accentPressed: Int,
        val onAccent: Int,
        val dialogSurface: Int,
        val dialogStroke: Int,
        val iconBackground: Int,
        val title: Int,
        val subtitle: Int,
        val optionSurface: Int,
        val optionSelectedSurface: Int,
        val optionStroke: Int,
        val checkUnselectedFill: Int,
        val checkUnselectedStroke: Int,
        val secondaryButtonFill: Int,
        val secondaryButtonStroke: Int
    )

    private data class RecordingOptionSpec(
        val viewId: Int,
        val source: DiagnosticSource,
        val summaryRes: Int
    )

    private val OPTION_SPECS = listOf(
        RecordingOptionSpec(R.id.optionCan, DiagnosticSource.CAN, R.string.recording_source_can_summary),
        RecordingOptionSpec(R.id.optionObd, DiagnosticSource.OBD, R.string.recording_source_obd_summary),
        RecordingOptionSpec(R.id.optionPerformance, DiagnosticSource.PERFORMANCE, R.string.recording_source_perf_summary)
    )

    fun show(context: Context, recordingContext: Context = context, stop: () -> Unit) {
        if (!canShow(context)) return
        val status = DiagnosticRecordingState.current()
        if (status.busy) {
            AlertUtils.show(context, context.getString(R.string.recording_busy))
            return
        }
        val palette = resolvePalette(recordingContext)
        val active = status.activeLabel
        if (active != null) {
            showTracked(
                context,
                LauncherDialogBuilder(context) { dialog -> applyDialogTheme(dialog, palette, null) }
                    .setTitle(R.string.recording_title)
                    .setMessage(activeMessage(context, status, active))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.recording_stop_save) { _, _ -> stop() }
            )
            return
        }

        val obdAvailable = CombinedDiagnosticRecording.obdAvailable(recordingContext)
        val selected = linkedSetOf<DiagnosticSource>()
        val pickerView = LayoutInflater.from(context).inflate(R.layout.dialog_diagnostic_recording_picker, null)
        var dialogRef: AlertDialog? = null

        OPTION_SPECS.forEach { spec ->
            val row = pickerView.findViewById<View>(spec.viewId)
            val enabled = spec.source != DiagnosticSource.OBD || obdAvailable
            row.findViewById<TextView>(R.id.txtOptionTitle).text = spec.source.label
            row.findViewById<TextView>(R.id.txtOptionSubtitle).text = context.getString(
                if (spec.source == DiagnosticSource.OBD && !obdAvailable) R.string.recording_source_obd_disabled_summary
                else spec.summaryRes
            )
            styleOptionRow(row, selected = false, enabled = enabled, palette = palette)
            if (enabled) {
                row.setOnClickListener {
                    val isSelected = if (selected.contains(spec.source)) {
                        selected.remove(spec.source)
                        false
                    } else {
                        selected.add(spec.source)
                        true
                    }
                    styleOptionRow(row, selected = isSelected, enabled = true, palette = palette)
                    setButtonEnabled(dialogRef?.getButton(AlertDialog.BUTTON_POSITIVE), selected.isNotEmpty())
                }
            }
        }

        val builder = LauncherDialogBuilder(context) { shown ->
            dialogRef = shown
            applyDialogTheme(shown, palette, context.getString(R.string.recording_picker_subtitle))
            setButtonEnabled(shown.getButton(AlertDialog.BUTTON_POSITIVE), selected.isNotEmpty())
        }
            .setTitle(R.string.recording_title)
            .setView(pickerView)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.recording_continue) { _, _ ->
                if (selected.isNotEmpty()) confirm(context, recordingContext, selected.toSet())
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
        val palette = resolvePalette(context)
        showTracked(
            context,
            LauncherDialogBuilder(context) { dialog -> applyDialogTheme(dialog, palette, null) }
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
        if (active != null) return activeMessage(context, status, active)
        if (status.canAccepting) return context.getString(R.string.recording_busy)
        return null
    }

    fun activeMessage(context: Context, status: DiagnosticRecordingStatus, sources: String): String =
        context.getString(
            if (status.obdLinkInterrupted) R.string.recording_active_obd_interrupted else R.string.recording_active,
            sources
        )

    private fun confirm(context: Context, recordingContext: Context, sources: Set<DiagnosticSource>) {
        if (!canShow(context)) return
        val palette = resolvePalette(recordingContext)
        showTracked(
            context,
            LauncherDialogBuilder(context) { dialog -> applyDialogTheme(dialog, palette, null) }
                .setTitle(R.string.recording_title)
                .setMessage(context.getString(R.string.recording_confirm, label(sources)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.recording_start) { _, _ -> CombinedDiagnosticRecording.start(recordingContext, sources) }
        )
    }

    private fun resolvePalette(context: Context): DialogThemePalette {
        val themeName = runCatching {
            ProfilePrefsManager(context).getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        }.getOrDefault(Prefs.Default.UI_THEME)
        val colors = ThemeManager.getThemeColors(themeName)
        val isLight = ThemeManager.isLightTheme(themeName)
        val onAccent = if (ContrastMath.contrastRatio(Color.WHITE, colors.accent) >= 4.5) {
            Color.WHITE
        } else {
            0xFF111111.toInt()
        }
        val optionSurface = if (isLight) {
            0xFFDCE4ED.toInt()
        } else {
            ColorUtils.blendARGB(0xFF1D232E.toInt(), colors.primary, 0.14f)
        }
        return DialogThemePalette(
            accent = colors.accent,
            accentPressed = ColorUtils.blendARGB(colors.accent, Color.BLACK, 0.22f),
            onAccent = onAccent,
            dialogSurface = if (isLight) {
                0xFFEAF0F6.toInt()
            } else {
                ColorUtils.blendARGB(0xFF141820.toInt(), colors.primary, 0.22f)
            },
            dialogStroke = if (isLight) {
                0x24000000
            } else {
                ColorUtils.setAlphaComponent(colors.accent, 0x3D)
            },
            iconBackground = ColorUtils.setAlphaComponent(colors.accent, if (isLight) 0x22 else 0x2E),
            title = if (isLight) 0xFF14181F.toInt() else Color.WHITE,
            subtitle = if (isLight) 0xFF4A5568.toInt() else 0xFFB8C2CE.toInt(),
            optionSurface = optionSurface,
            optionSelectedSurface = ColorUtils.blendARGB(optionSurface, colors.accent, if (isLight) 0.14f else 0.20f),
            optionStroke = if (isLight) 0x22000000 else 0x1FFFFFFF,
            checkUnselectedFill = if (isLight) 0x12000000 else 0x14FFFFFF,
            checkUnselectedStroke = if (isLight) 0x38000000 else 0x38FFFFFF,
            secondaryButtonFill = if (isLight) 0xFFD4DCE6.toInt() else 0xFF232934.toInt(),
            secondaryButtonStroke = if (isLight) 0x24000000 else 0x26FFFFFF
        )
    }

    private fun applyDialogTheme(dialog: AlertDialog, palette: DialogThemePalette, subtitle: String?) {
        val density = dialog.context.resources.displayMetrics.density
        val strokePx = (density + 0.5f).toInt().coerceAtLeast(1)
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(palette.dialogSurface)
            cornerRadius = 20f * density
            setStroke(strokePx, palette.dialogStroke)
        })
        dialog.findViewById<ImageView>(R.id.imgIcon)?.apply {
            background = GradientDrawable().apply {
                setColor(palette.iconBackground)
                cornerRadius = 14f * density
            }
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(palette.accent))
        }
        dialog.findViewById<TextView>(R.id.txtTitle)?.setTextColor(palette.title)
        dialog.findViewById<TextView>(R.id.txtSubtitle)?.apply {
            if (subtitle.isNullOrBlank()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = subtitle
                setTextColor(palette.subtitle)
            }
        }
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(palette.subtitle)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            val states = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), roundedRect(palette.accentPressed, 12f * density))
                addState(intArrayOf(), roundedRect(palette.accent, 12f * density))
            }
            background = states
            setTextColor(palette.onAccent)
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
            background = roundedRect(palette.secondaryButtonFill, 12f * density, strokePx, palette.secondaryButtonStroke)
            setTextColor(palette.title)
        }
    }

    private fun styleOptionRow(row: View, selected: Boolean, enabled: Boolean, palette: DialogThemePalette) {
        val density = row.resources.displayMetrics.density
        val strokePx = (if (selected) 1.5f * density else density).toInt().coerceAtLeast(1)
        row.isEnabled = enabled
        row.isClickable = enabled
        row.isSelected = selected
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.CheckBox::class.java.name
                info.isCheckable = true
                info.isChecked = selected
            }
        }
        row.alpha = if (enabled) 1f else 0.52f
        row.background = roundedRect(
            fill = if (selected) palette.optionSelectedSurface else palette.optionSurface,
            radiusPx = 14f * density,
            strokePx = strokePx,
            strokeColor = if (selected) palette.accent else palette.optionStroke
        )
        row.findViewById<TextView>(R.id.txtOptionTitle)?.setTextColor(palette.title)
        row.findViewById<TextView>(R.id.txtOptionSubtitle)?.setTextColor(palette.subtitle)
        row.findViewById<ImageView>(R.id.imgOptionCheck)?.apply {
            visibility = if (enabled) View.VISIBLE else View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) palette.accent else palette.checkUnselectedFill)
                setStroke(
                    (1.5f * density).toInt().coerceAtLeast(1),
                    if (selected) palette.accent else palette.checkUnselectedStroke
                )
            }
            ImageViewCompat.setImageTintList(
                this,
                ColorStateList.valueOf(if (selected) palette.onAccent else Color.TRANSPARENT)
            )
        }
    }

    private fun roundedRect(
        fill: Int,
        radiusPx: Float,
        strokePx: Int = 0,
        strokeColor: Int = Color.TRANSPARENT
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx
        if (strokePx > 0) setStroke(strokePx, strokeColor)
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

    private fun showTracked(context: Context, builder: AlertDialog.Builder): AlertDialog? {
        activeDialog?.get()?.takeIf { it.isShowing }?.dismiss()
        val dialog = builder.create()
        val owner = context.findLifecycleOwner()
        val observer = if (owner != null) {
            object : DefaultLifecycleObserver {
                override fun onPause(owner: LifecycleOwner) {
                    if (dialog.isShowing) dialog.dismiss()
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    if (dialog.isShowing) dialog.dismiss()
                }
            }
        } else null
        dialog.setOnDismissListener {
            if (owner != null && observer != null) owner.lifecycle.removeObserver(observer)
            if (activeDialog?.get() === dialog) activeDialog = null
        }
        return showCreatedDialog(dialog, owner, observer)
    }

    internal fun showCreatedDialog(
        dialog: AlertDialog,
        owner: LifecycleOwner?,
        observer: DefaultLifecycleObserver?
    ): AlertDialog? {
        try {
            dialog.show()
        } catch (_: android.view.WindowManager.BadTokenException) {
            return null
        }
        activeDialog = WeakReference(dialog)
        if (owner != null && observer != null) owner.lifecycle.addObserver(observer)
        return dialog
    }

    fun label(sources: Set<DiagnosticSource>): String = CombinedDiagnosticRecording.formatSources(sources)
}
