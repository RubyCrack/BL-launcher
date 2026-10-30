package com.ruben.launcherruby.ui.home.startup.overlay

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager

/** Cached views and one-time theme styling; no window ownership or return decisions. */
internal class AutoResumeOverlayPresentation(private val root: View, onClick: () -> Unit, onReturnNow: () -> Unit) {
    private val content = root.findViewById<View>(R.id.contentContainer)
    private val home = root.findViewById<TextView>(R.id.btnReturnHome)
    private val title = root.findViewById<TextView>(R.id.tvMessage)
    private val action = root.findViewById<TextView>(R.id.btnAction)
    private val countdown = root.findViewById<TextView>(R.id.tvCountdown)
    private val progress = root.findViewById<ProgressBar>(R.id.progressBar)
    private var lastState: AutoResumeCountdownController.State? = null

    init {
        content.setOnClickListener { onClick() }
        home.setOnClickListener { onReturnNow() }
    }

    fun applyTheme(themeName: String) {
        val theme = ThemeManager.getThemeColors(themeName)
        val light = themeName == "Light"
        val surface = if (light) 0xFFF2F4F8.toInt()
            else ColorUtils.blendARGB(theme.primary, 0xFF181C24.toInt(), 0.7f)
        val primary = if (light) 0xFF18202C.toInt() else 0xFFF2F2F2.toInt()
        var accent = theme.accent
        val contrastTarget = if (light) Color.BLACK else Color.WHITE
        for (step in 0..20) {
            accent = ColorUtils.blendARGB(theme.accent, contrastTarget, step / 20f)
            if (ColorUtils.calculateContrast(accent, surface) >= 4.5) break
        }
        val density = root.resources.displayMetrics.density
        fun shape(color: Int, radius: Float) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius * density
        }
        root.background = shape(surface, 20f).apply {
            setStroke(density.toInt().coerceAtLeast(1), ColorUtils.blendARGB(surface, accent, 0.35f))
        }
        content.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 38)),
            null, shape(Color.WHITE, 12f))
        home.setTextColor(primary)
        home.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 38)),
            shape(ColorUtils.blendARGB(surface, accent, 0.15f), 12f), null)
        title.setTextColor(primary)
        action.setTextColor(accent)
        countdown.setTextColor(primary)
        countdown.background = shape(ColorUtils.blendARGB(surface, accent, 0.08f), 16f)
        progress.progressTintList = ColorStateList.valueOf(accent)
        progress.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.blendARGB(surface, primary, 0.15f))
    }

    fun render(state: AutoResumeCountdownController.State) {
        if (state == lastState) return
        lastState = state
        if (state.phase == AutoResumeCountdownController.Phase.FINISHED) {
            home.isEnabled = false
            content.isEnabled = false
            return
        }
        home.isEnabled = state.phase == AutoResumeCountdownController.Phase.COUNTING || state.phase == AutoResumeCountdownController.Phase.MANUAL
        val manual = state.phase == AutoResumeCountdownController.Phase.MANUAL
        title.setText(if (manual) R.string.auto_resume_paused else R.string.auto_resume_title)
        action.setText(if (manual) R.string.auto_resume_return_action else R.string.auto_resume_stay)
        countdown.text = if (manual) "—" else root.context.getString(R.string.auto_resume_seconds, state.seconds)
        progress.visibility = if (manual) View.INVISIBLE else View.VISIBLE
        progress.progress = state.progress
        content.isEnabled = state.phase == AutoResumeCountdownController.Phase.COUNTING || manual
        content.contentDescription = if (manual) "${title.text}. ${action.text}"
            else "${root.context.getString(R.string.auto_resume_returning, state.seconds)}. ${action.text}"
    }
}
