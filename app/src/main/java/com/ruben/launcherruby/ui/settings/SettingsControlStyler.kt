package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import java.util.ArrayDeque

internal class SettingsControlStyler(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager
) {
    fun applySettingsChrome(
        animatedBackground: AnimatedGradientView,
        sidebarContainer: MaterialCardView,
        sidebar: View,
        sidebarSelection: View,
        backButton: TextView
    ) {
        val palette = activePalette()
        val darkChrome = activeDarkChrome()
        if (palette != null) {
            animatedBackground.setColores(palette.backgroundPrimary, palette.backgroundSecondary)
        }

        sidebarContainer.setCardBackgroundColor(palette?.sidebarSurface ?: darkChrome.sidebarSurface)
        sidebarContainer.cardElevation = dp(2).toFloat()
        sidebarContainer.radius = dp(18).toFloat()
        sidebarContainer.strokeColor = palette?.cardStroke ?: darkChrome.cardStroke
        sidebar.background = null
        sidebarSelection.background = roundedSurface(
            palette?.sidebarSelection ?: darkChrome.sidebarSelection,
            radiusDp = 14
        )
        backButton.background = roundedSurface(
            palette?.backSurface ?: darkChrome.backSurface,
            radiusDp = 12,
            strokeColor = palette?.cardStroke ?: darkChrome.cardStroke
        )
    }

    fun applySegmentOptionState(option: TextView, selected: Boolean, styleBackground: Boolean) {
        val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val style = SettingsPalettePolicy.segmentOptionStyle(themeName, selected)
        option.isSelected = selected
        option.setTextColor(style.textColor)
        option.alpha = style.alpha
        if (!styleBackground) return

        val palette = SettingsPalettePolicy.forTheme(themeName)
        (option.background as? GradientDrawable)?.apply {
            when {
                palette != null && selected -> {
                    setColor(palette.selectedSurface)
                    setStroke(dp(1), palette.cardStroke)
                }
                palette != null -> {
                    setColor(palette.controlSurface)
                    setStroke(0, Color.TRANSPARENT)
                }
                selected -> {
                    setColor(Color.WHITE)
                    setStroke(0, Color.TRANSPARENT)
                }
                else -> {
                    setColor(DARK_INLINE_CONTROL_SURFACE)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
        }
    }

    fun applySectionTabState(tab: TextView, active: Boolean) {
        tab.isSelected = active
        tab.alpha = 1f
        tab.paint.isFakeBoldText = active
        tab.setTextColor(sectionTabTextColor(active))
        tab.backgroundTintList = ColorStateList.valueOf(featureTabBackgroundColor(active))
        tab.invalidate()
    }

    fun applyChoiceCardState(card: MaterialCardView, selected: Boolean) {
        val palette = activePalette()
        val darkChrome = activeDarkChrome()
        card.isSelected = selected
        card.isChecked = selected
        card.setCardBackgroundColor(
            if (selected) palette?.selectedSurface ?: darkChrome.controlSurface
            else palette?.cardSurface ?: darkChrome.cardSurface
        )
        card.strokeColor = if (selected) palette?.textPrimary ?: darkChrome.accentStroke
            else palette?.cardStroke ?: darkChrome.cardStroke
        card.strokeWidth = dp(if (selected) 2 else 1)
    }

    fun applyThemeSample(chip: TextView, theme: String, selected: Boolean) {
        val colors = ThemeManager.getThemeColors(theme)
        val start = colors.primary
        val end = colors.secondary
        val foreground = if (minOf(ColorUtils.calculateContrast(Color.WHITE, start),
                ColorUtils.calculateContrast(Color.WHITE, end)) >= 4.5) Color.WHITE else Color.BLACK
        chip.isSelected = selected
        chip.paint.isFakeBoldText = selected
        chip.setTextColor(foreground)
        chip.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end)).apply {
            cornerRadius = dp(12).toFloat()
            setStroke(dp(if (selected) 3 else 1), if (selected) foreground else colors.accent)
        }
        val check = ContextCompat.getDrawable(context, R.drawable.ic_check)!!.mutate().apply {
            setTint(foreground)
            setBounds(0, 0, dp(20), dp(20))
            alpha = if (selected) 255 else 0
        }
        val spacer = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT).apply {
            setBounds(0, 0, dp(20), dp(20))
        }
        chip.setCompoundDrawablesRelative(spacer, null, check, null)
        chip.compoundDrawablePadding = dp(8)
    }

    fun sectionTabTextColor(active: Boolean): Int {
        val palette = activePalette()
        return when {
            active && palette != null -> palette.textPrimary
            active -> Color.BLACK
            palette != null -> palette.textSecondary
            else -> COLOR_INACTIVO
        }
    }

    fun featureTabBackgroundColor(active: Boolean): Int {
        val palette = activePalette()
        return when {
            palette != null && active -> palette.selectedSurface
            palette != null -> palette.controlSurface
            active -> DARK_CHIP_ACTIVE_BG
            else -> DARK_CHIP_BG
        }
    }

    internal fun normalizeSettingsControl(view: View) {
        when (view) {
            is MaterialButton -> styleMaterialButton(view)
            is TextView -> {
                if (view.isClickable && view.background != null) {
                    view.minHeight = maxOf(view.minHeight, dp(64))
                    view.includeFontPadding = false
                    view.gravity = view.gravity or android.view.Gravity.CENTER_VERTICAL
                }
            }
        }
    }

    internal fun applyContrastControlStyles(view: View) {
        styleSettingsSurface(view)
        if (view is MaterialButton) styleMaterialButton(view)
        if (view is TextView) styleInlineTextControl(view)
        applyPressedFeedback(view)
        styleInteractiveControls(view)
    }

    private fun styleInteractiveControls(view: View) {
        when (view) {
            is SeekBar -> styleSeekBar(view)
            is ProgressBar -> styleProgressBar(view)
            is EditText -> styleEditText(view)
            is SwitchCompat -> styleSwitch(view)
            is TextView -> {
                styleActionTextView(view)
                styleSegmentOption(view)
            }
            is ImageView -> styleImageView(view)
            else -> styleDotIndicator(view)
        }
    }

    private fun styleSwitch(switch: SwitchCompat) {
        val palette = activePalette()
        switch.setTextColor(palette?.textPrimary ?: Color.WHITE)
        if (palette != null) {
            val thumbStates = arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            )
            val thumbColors = intArrayOf(
                palette.textPrimary,
                0xFF8E95A2.toInt()
            )
            val trackStates = arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            )
            val trackColors = intArrayOf(
                0x66000000,
                0x22000000
            )
            switch.thumbTintList = ColorStateList(thumbStates, thumbColors)
            switch.trackTintList = ColorStateList(trackStates, trackColors)
        } else {
            switch.thumbTintList = ColorStateList.valueOf(Color.WHITE)
            switch.trackTintList = ColorStateList.valueOf(0x40FFFFFF)
        }
    }

    private fun styleSegmentOption(view: TextView) {
        val parent = view.parent as? ViewGroup ?: return
        val isSegmentControl = parent.getTag(R.id.tag_settings_surface_kind) == SURFACE_KIND_CONTROL ||
            (view.background is android.graphics.drawable.StateListDrawable)
        if (!isSegmentControl) return
        val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val style = SettingsPalettePolicy.segmentOptionStyle(themeName, view.isSelected)
        view.setTextColor(style.textColor)
        if (view.isEnabled) view.alpha = style.alpha
    }

    private fun styleImageView(imageView: ImageView) {
        val isInfoBtn = imageView.contentDescription == "Información" ||
            imageView.id == R.id.btnGlobalDynamicInfo ||
            imageView.id == R.id.infoMotionPresets ||
            (imageView.id != View.NO_ID && runCatching { imageView.resources.getResourceEntryName(imageView.id).contains("Info", ignoreCase = true) }.getOrDefault(false))
        if (!isInfoBtn) return
        val palette = activePalette()
        if (palette != null) {
            imageView.imageTintList = ColorStateList.valueOf(palette.textSecondary)
            imageView.alpha = 0.85f
        } else {
            imageView.imageTintList = null
            imageView.alpha = 0.65f
        }
    }

    private fun styleSeekBar(seekBar: SeekBar) {
        if (seekBar.id == R.id.seekLedR || seekBar.id == R.id.seekLedG || seekBar.id == R.id.seekLedB) return
        val palette = activePalette()
        val tintColor = palette?.textPrimary ?: Color.WHITE
        val trackBgColor = palette?.cardStroke ?: 0x33FFFFFF
        val tintList = ColorStateList.valueOf(tintColor)
        val trackBgList = ColorStateList.valueOf(trackBgColor)
        seekBar.progressTintList = tintList
        seekBar.thumbTintList = tintList
        seekBar.progressBackgroundTintList = trackBgList
    }

    private fun styleProgressBar(progressBar: ProgressBar) {
        val palette = activePalette()
        val tintColor = palette?.textPrimary ?: Color.WHITE
        val tintList = ColorStateList.valueOf(tintColor)
        progressBar.progressTintList = tintList
        progressBar.indeterminateTintList = tintList
    }

    private fun styleEditText(editText: EditText) {
        val palette = activePalette()
        if (palette != null) {
            editText.setTextColor(palette.textPrimary)
            editText.setHintTextColor(palette.textSecondary)
            editText.backgroundTintList = ColorStateList.valueOf(palette.cardStroke)
        } else {
            editText.setTextColor(Color.WHITE)
            editText.setHintTextColor(0x88FFFFFF.toInt())
            editText.backgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
        }
    }

    private fun styleActionTextView(view: TextView) {
        val tagged = view.getTag(R.id.tag_settings_surface_kind) as? Int
        val isActionBtn = tagged == SURFACE_KIND_ACTION_BTN ||
            (view.id in ACTION_BUTTON_IDS) ||
            (backgroundColor(view.background) == DARK_ACTION_BTN_SURFACE).also {
                if (it) view.setTag(R.id.tag_settings_surface_kind, SURFACE_KIND_ACTION_BTN)
            }
        if (!isActionBtn) return

        view.setTag(R.id.tag_settings_surface_kind, SURFACE_KIND_ACTION_BTN)
        val palette = activePalette()
        if (view.id == R.id.btnSwitchProfile) {
            view.background = roundedSurface(
                palette?.selectedSurface ?: Color.WHITE,
                radiusDp = 14,
                strokeColor = palette?.cardStroke ?: Color.TRANSPARENT
            )
            applyManagedTextColor(view, palette?.textPrimary ?: Color.BLACK)
            return
        }
        if (palette != null) {
            view.background = roundedSurface(
                palette.controlSurface,
                radiusDp = 14,
                strokeColor = palette.cardStroke
            )
            applyManagedTextColor(view, palette.textPrimary)
        } else {
            view.background = ContextCompat.getDrawable(context, R.drawable.bg_action_btn)
            applyManagedTextColor(view, Color.WHITE)
        }
    }

    private fun styleDotIndicator(view: View) {
        if (view.id !in setOf(
                R.id.dotClassic,
                R.id.dotCard,
                R.id.dotPerformance
            )
        ) return
        val palette = activePalette()
        val color = palette?.textPrimary ?: Color.WHITE
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    internal fun applyManagedTextColor(textView: TextView, color: Int) {
        textView.setTextColor(color)
        if (textView.compoundDrawablesRelative.any { it != null }) {
            textView.compoundDrawableTintList = ColorStateList.valueOf(color)
        }
    }

    internal fun applyPermissionStatusBackground(textView: TextView, themeName: String?, color: Int) {
        val drawable = (textView.background as? GradientDrawable)?.mutate() as? GradientDrawable
            ?: GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                if (textView.typeface?.isBold != true) textView.setTypeface(textView.typeface, android.graphics.Typeface.BOLD)
            }
        if (textView.background !== drawable) textView.background = drawable
        textView.setPadding(dp(12), dp(6), dp(12), dp(6))
        drawable.setColor(SettingsPalettePolicy.permissionStatusBackgroundColor(themeName, color))
    }

    private fun applyPressedFeedback(view: View) {
        if (!view.isClickable) return
        if (view !is ViewGroup) return

        val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val color = ColorStateList.valueOf(SettingsPalettePolicy.pressedFeedbackColor(themeName))
        val existing = view.getTag(R.id.tag_settings_press_feedback) as? RippleDrawable
        if (existing != null) {
            existing.setColor(color)
            return
        }
        if (view.foreground != null) return

        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = if (view is CardView) view.radius else dp(16).toFloat()
        }
        val ripple = RippleDrawable(color, null, mask)
        view.foreground = ripple
        view.setTag(R.id.tag_settings_press_feedback, ripple)
    }

    internal fun styleMaterialButton(button: MaterialButton) {
        val palette = activePalette()
        button.backgroundTintList = ColorStateList.valueOf(palette?.controlSurface ?: DARK_BUTTON_SURFACE)
        button.strokeColor = ColorStateList.valueOf(palette?.cardStroke ?: DARK_SURFACE_STROKE)
        button.strokeWidth = dp(1)
        button.cornerRadius = dp(12)
        button.setTextColor(palette?.textPrimary ?: Color.WHITE)
        button.isAllCaps = false
    }

    internal fun styleInlineTextControl(textView: TextView) {
        val palette = activePalette() ?: return
        val tint = textView.backgroundTintList?.defaultColor ?: return
        if (tint != DARK_INLINE_CONTROL_SURFACE) return
        textView.backgroundTintList = ColorStateList.valueOf(palette.controlSurface)
        textView.setTextColor(palette.textPrimary)
    }

    internal fun styleSettingsSurface(view: View) {
        if (view is MaterialCardView && view.isCheckable) {
            applyChoiceCardState(view, view.isSelected)
            return
        }
        val group = view as? ViewGroup ?: return
        val taggedKind = group.getTag(R.id.tag_settings_surface_kind) as? Int
        val kind = taggedKind ?: when (backgroundColor(group.background)) {
            DARK_CARD_SURFACE -> SURFACE_KIND_CARD
            DARK_CONTROL_SURFACE -> SURFACE_KIND_CONTROL
            else -> return
        }.also { group.setTag(R.id.tag_settings_surface_kind, it) }

        val palette = activePalette()
        val darkChrome = activeDarkChrome()
        group.background = when (kind) {
            SURFACE_KIND_CONTROL -> roundedSurface(
                palette?.controlSurface ?: darkChrome.controlSurface,
                radiusDp = 24,
                strokeColor = palette?.cardStroke ?: darkChrome.cardStroke
            )
            else -> roundedSurface(
                palette?.cardSurface ?: darkChrome.cardSurface,
                radiusDp = 16,
                strokeColor = palette?.cardStroke ?: darkChrome.cardStroke
            )
        }
    }

    internal fun settingsCardBackground(): Drawable? =
        ContextCompat.getDrawable(context, R.drawable.bg_settings_card)

    internal fun backgroundColor(view: View): Int? = backgroundColor(view.background)

    internal fun styleDivider(view: View, lightTheme: Boolean) {
        view.setBackgroundColor(if (lightTheme) LIGHT_DIVIDER else DARK_DIVIDER)
    }

    private fun roundedSurface(color: Int, radiusDp: Int, strokeColor: Int? = null) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun backgroundColor(drawable: Drawable?): Int? {
        if (drawable == null) return null
        val pending = ArrayDeque<Drawable>()
        pending.add(drawable)
        while (pending.isNotEmpty()) {
            when (val current = pending.removeFirst()) {
                is GradientDrawable -> current.color?.defaultColor?.let { return it }
                is LayerDrawable -> {
                    for (index in current.numberOfLayers - 1 downTo 0) {
                        pending.addFirst(current.getDrawable(index))
                    }
                }
            }
        }
        return null
    }

    private fun activePalette(): SettingsPalette? =
        SettingsPalettePolicy.forTheme(
            profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        )

    private fun activeDarkChrome(): DarkThemeChrome =
        SettingsPalettePolicy.darkChrome(
            profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        )

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        private const val SURFACE_KIND_CARD = 1
        private const val SURFACE_KIND_CONTROL = 2
        private const val SURFACE_KIND_ACTION_BTN = 3
        private val DARK_ACTION_BTN_SURFACE = "#28FFFFFF".toColorInt()
        private val ACTION_BUTTON_IDS = setOf(
            R.id.btnSwitchProfile,
            R.id.btnSeleccionarNavApp,
            R.id.btnSeleccionarPhoneApp,
            R.id.btnSeleccionarSearchApp,
            R.id.btnObtenerActuales,
            R.id.btnGuardarCoordenadas
        )
        private val COLOR_INACTIVO = "#BBFFFFFF".toColorInt()
        private val LIGHT_DIVIDER = "#22000000".toColorInt()
        private val DARK_DIVIDER = "#33FFFFFF".toColorInt()
        private val DARK_CARD_SURFACE = "#1A1C20".toColorInt()
        private val DARK_CONTROL_SURFACE = "#181923".toColorInt()
        private val DARK_BUTTON_SURFACE = "#252331".toColorInt()
        private val DARK_INLINE_CONTROL_SURFACE = "#2A2A3A".toColorInt()
        private val DARK_SIDEBAR_SURFACE = "#0D0D18".toColorInt()
        private val DARK_SIDEBAR_SELECTION = "#34343D".toColorInt()
        private val DARK_BACK_SURFACE = "#292A34".toColorInt()
        private val DARK_SURFACE_STROKE = "#1FFFFFFF".toColorInt()
        private val DARK_CONTROL_STROKE = "#1FFFFFFF".toColorInt()
        private val DARK_CHIP_BG = "#1AFFFFFF".toColorInt()
        private val DARK_CHIP_ACTIVE_BG = "#CCFFFFFF".toColorInt()
    }
}
