package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.core.view.children
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.views.AnimatedGradientView

class SettingsUiStyler(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager
) {

    fun applyCommonTabStyle(root: View) {
        normalizeDirectBlocks(root)
        normalizeSettingsControls(root)
    }

    fun applyLightThemeContrast(root: View) {
        adjustLightThemeContrast(root, preserveSurfaceText = false)
    }

    fun applySettingsChrome(
        animatedBackground: AnimatedGradientView,
        sidebarContainer: MaterialCardView,
        sidebar: View,
        sidebarSelection: View,
        backButton: TextView
    ) {
        val palette = activePalette()
        if (palette != null) {
            animatedBackground.setColores(palette.backgroundPrimary, palette.backgroundSecondary)
        }

        sidebarContainer.setCardBackgroundColor(palette?.sidebarSurface ?: DARK_SIDEBAR_SURFACE)
        sidebarContainer.cardElevation = dp(2).toFloat()
        sidebarContainer.radius = dp(18).toFloat()
        sidebarContainer.strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE
        sidebar.background = null
        sidebarSelection.background = roundedSurface(
            palette?.sidebarSelection ?: DARK_SIDEBAR_SELECTION,
            radiusDp = 14
        )
        backButton.background = roundedSurface(
            palette?.backSurface ?: DARK_BACK_SURFACE,
            radiusDp = 12,
            strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE
        )
    }

    fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun isLightThemeActive(): Boolean =
        profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == "Light"

    fun createThemeBackground(active: Boolean, lightTheme: Boolean = isLightThemeActive()) =
        GradientDrawable().apply {
            val palette = SettingsPalettePolicy.forTheme(if (lightTheme) "Light" else null)
            setColor(
                when {
                    active && palette != null -> palette.selectedSurface
                    active -> Color.BLACK
                    palette != null -> palette.controlSurface
                    else -> DARK_CHIP_BG
                }
            )
            cornerRadius = CHIP_CORNER_RADIUS
            if (active && palette == null) setStroke(CHIP_STROKE_ACTIVE_WIDTH, Color.WHITE)
            else if (palette != null) setStroke(CHIP_STROKE_LIGHT_WIDTH, palette.cardStroke)
        }

    fun themeChipTextColor(active: Boolean, lightTheme: Boolean = isLightThemeActive()): Int =
        when {
            active && lightTheme -> activePalette()?.textPrimary ?: LIGHT_TEXT_PRIMARY
            active -> Color.WHITE
            lightTheme -> activePalette()?.textSecondary ?: LIGHT_TEXT_SECONDARY
            else -> COLOR_INACTIVO
        }

    fun updateThemeChip(chip: TextView, theme: String, lightTheme: Boolean) {
        val current = chip.tag == theme || chip.text == theme
        chip.setTextColor(themeChipTextColor(current, lightTheme))
        (chip.background as? GradientDrawable)?.apply {
            applyThemeChipBackground(current, lightTheme)
        }
    }

    fun sectionTabTextColor(active: Boolean): Int =
        when {
            active && isLightThemeActive() -> activePalette()?.textPrimary ?: LIGHT_TEXT_PRIMARY
            active -> Color.BLACK
            isLightThemeActive() -> activePalette()?.textSecondary ?: LIGHT_TEXT_SECONDARY
            else -> COLOR_INACTIVO
        }

    fun featureTabBackgroundColor(active: Boolean): Int = when {
        isLightThemeActive() && active -> activePalette()?.selectedSurface ?: LIGHT_CHIP_BG
        isLightThemeActive() -> activePalette()?.controlSurface ?: LIGHT_CHIP_BG
        active -> DARK_CHIP_ACTIVE_BG
        else -> DARK_CHIP_BG
    }

    fun applySegmentOptionState(option: TextView, selected: Boolean, styleBackground: Boolean = false) {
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
                    setColor(Color.BLACK)
                    setStroke(dp(2), Color.WHITE)
                }
                else -> {
                    setColor(DARK_INLINE_CONTROL_SURFACE)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
        }
    }

    private fun normalizeDirectBlocks(root: View) {
        val content = when (root) {
            is ScrollView -> root.getChildAt(0) as? LinearLayout
            is LinearLayout -> root
            else -> null
        } ?: return

        val horizontalPadding = dp(20)
        if (content.paddingStart < horizontalPadding || content.paddingEnd < horizontalPadding) {
            content.setPadding(
                maxOf(content.paddingStart, horizontalPadding),
                content.paddingTop,
                maxOf(content.paddingEnd, horizontalPadding),
                maxOf(content.paddingBottom, dp(28))
            )
        }

        content.children.forEach { child ->
            if (child !is LinearLayout || child.background != null) return@forEach
            if (child.tag == TAG_SUBTAB_BAR) return@forEach
            if (child.layoutParams.width != ViewGroup.LayoutParams.MATCH_PARENT) return@forEach
            child.background = ContextCompat.getDrawable(context, R.drawable.bg_settings_card)
            child.setPadding(
                maxOf(child.paddingStart, dp(18)),
                maxOf(child.paddingTop, dp(16)),
                maxOf(child.paddingEnd, dp(18)),
                maxOf(child.paddingBottom, dp(16))
            )
            (child.layoutParams as? LinearLayout.LayoutParams)?.let { layoutParams ->
                layoutParams.bottomMargin = maxOf(layoutParams.bottomMargin, dp(14))
                child.layoutParams = layoutParams
            }
        }
    }

    private fun normalizeSettingsControls(view: View) {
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

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                normalizeSettingsControls(view.getChildAt(i))
            }
        }
    }

    private fun adjustLightThemeContrast(view: View, preserveSurfaceText: Boolean) {
        styleSettingsSurface(view)
        if (view is MaterialButton) styleMaterialButton(view)
        if (view is TextView) styleInlineTextControl(view)
        adjustLightThemeDivider(view)
        when (view) {
            is TextView -> adjustLightThemeText(view, preserveSurfaceText)
            is ViewGroup -> {
                val preserveChildText = backgroundColor(view.background)?.let {
                    ThemeManager.luminance(it) < DARK_SURFACE_LUMINANCE
                } ?: preserveSurfaceText
                for (i in 0 until view.childCount) {
                    adjustLightThemeContrast(view.getChildAt(i), preserveChildText)
                }
            }
        }
    }

    private fun adjustLightThemeText(textView: TextView, preserveSurfaceText: Boolean) {
        if (textView.tag == TAG_KEEP_LIGHT_TEXT && (!isLightThemeActive() || preserveSurfaceText)) {
            textView.setTextColor(Color.WHITE)
            return
        }
        if (textView.tag == TAG_SECTION_TAB) {
            textView.setTextColor(sectionTabTextColor(textView.isSelected))
            return
        }
        if (preserveSurfaceText) return
        if (textView.background != null) return

        val actual = textView.currentTextColor
        val alpha = Color.alpha(actual)
        if (isLightThemeActive()) {
            if (ThemeManager.luminance(actual) < LIGHT_LUMINANCE_THRESHOLD) return
            val palette = activePalette()
            val base = if (alpha < LIGHT_ALPHA_SEMITRANSPARENT) {
                palette?.textSecondary ?: LIGHT_TEXT_SECONDARY
            } else {
                palette?.textPrimary ?: LIGHT_TEXT_PRIMARY
            }
            textView.setTextColor(
                Color.argb(
                    alpha.coerceAtLeast(LIGHT_ALPHA_MIN),
                    Color.red(base),
                    Color.green(base),
                    Color.blue(base)
                )
            )
        } else if (isManagedLightTextColor(actual)) {
            textView.setTextColor(Color.argb(alpha, 255, 255, 255))
        }
    }

    private fun isManagedLightTextColor(color: Int): Boolean {
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        return (red == Color.red(LIGHT_TEXT_PRIMARY) && green == Color.green(LIGHT_TEXT_PRIMARY) && blue == Color.blue(LIGHT_TEXT_PRIMARY)) ||
            (red == Color.red(LIGHT_TEXT_SECONDARY) && green == Color.green(LIGHT_TEXT_SECONDARY) && blue == Color.blue(LIGHT_TEXT_SECONDARY))
    }

    private fun adjustLightThemeDivider(view: View) {
        val layoutParams = view.layoutParams ?: return
        if (layoutParams.height == 1 || layoutParams.width == 1) {
            view.setBackgroundColor(if (isLightThemeActive()) LIGHT_DIVIDER else "#33FFFFFF".toColorInt())
        }
    }

    private fun GradientDrawable.applyThemeChipBackground(current: Boolean, lightTheme: Boolean) {
        val palette = SettingsPalettePolicy.forTheme(if (lightTheme) "Light" else null)
        if (current) {
            setColor(palette?.selectedSurface ?: Color.BLACK)
            setStroke(
                if (palette != null) CHIP_STROKE_LIGHT_WIDTH else CHIP_STROKE_ACTIVE_WIDTH,
                palette?.cardStroke ?: Color.WHITE
            )
            return
        }

        setColor(palette?.controlSurface ?: DARK_CHIP_BG)
        setStroke(
            if (palette != null) CHIP_STROKE_LIGHT_WIDTH else 0,
            palette?.cardStroke ?: Color.TRANSPARENT
        )
    }

    private fun styleMaterialButton(button: MaterialButton) {
        val palette = activePalette()
        button.backgroundTintList = ColorStateList.valueOf(palette?.controlSurface ?: DARK_BUTTON_SURFACE)
        button.strokeColor = ColorStateList.valueOf(palette?.cardStroke ?: DARK_SURFACE_STROKE)
        button.strokeWidth = dp(1)
        button.cornerRadius = dp(12)
        button.setTextColor(palette?.textPrimary ?: Color.WHITE)
        button.isAllCaps = false
    }

    private fun styleInlineTextControl(textView: TextView) {
        val palette = activePalette() ?: return
        val tint = textView.backgroundTintList?.defaultColor ?: return
        if (tint != DARK_INLINE_CONTROL_SURFACE) return
        textView.backgroundTintList = ColorStateList.valueOf(palette.controlSurface)
        textView.setTextColor(palette.textPrimary)
    }

    private fun styleSettingsSurface(view: View) {
        val group = view as? ViewGroup ?: return
        val taggedKind = group.getTag(R.id.tag_settings_surface_kind) as? Int
        val kind = taggedKind ?: when (backgroundColor(group.background)) {
            DARK_CARD_SURFACE -> SURFACE_KIND_CARD
            DARK_CONTROL_SURFACE -> SURFACE_KIND_CONTROL
            else -> return
        }.also { group.setTag(R.id.tag_settings_surface_kind, it) }

        val palette = activePalette()
        group.background = when (kind) {
            SURFACE_KIND_CONTROL -> roundedSurface(
                palette?.controlSurface ?: DARK_CONTROL_SURFACE,
                radiusDp = 24,
                strokeColor = palette?.cardStroke ?: DARK_CONTROL_STROKE
            )
            else -> roundedSurface(
                palette?.cardSurface ?: DARK_CARD_SURFACE,
                radiusDp = 14,
                strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE
            )
        }
    }

    private fun roundedSurface(color: Int, radiusDp: Int, strokeColor: Int? = null) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun backgroundColor(drawable: Drawable?): Int? = when (drawable) {
        is GradientDrawable -> drawable.color?.defaultColor
        is LayerDrawable -> (0 until drawable.numberOfLayers)
            .firstNotNullOfOrNull { backgroundColor(drawable.getDrawable(it)) }
        else -> null
    }

    private fun activePalette(): SettingsPalette? =
        SettingsPalettePolicy.forTheme(
            profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        )

    private companion object {
        private const val TAG_SECTION_TAB = "settings_section_tab"
        private const val TAG_SUBTAB_BAR = "settings_subtab_bar"
        private const val TAG_KEEP_LIGHT_TEXT = "settings_keep_light_text"
        private const val SURFACE_KIND_CARD = 1
        private const val SURFACE_KIND_CONTROL = 2
        private val COLOR_INACTIVO = "#BBFFFFFF".toColorInt()
        private val LIGHT_TEXT_PRIMARY = "#252936".toColorInt()
        private val LIGHT_TEXT_SECONDARY = "#626978".toColorInt()
        private val LIGHT_DIVIDER = "#22000000".toColorInt()
        private val LIGHT_CHIP_BG = "#EEF2F7".toColorInt()
        private val DARK_CARD_SURFACE = "#201E27".toColorInt()
        private val DARK_CONTROL_SURFACE = "#181923".toColorInt()
        private val DARK_BUTTON_SURFACE = "#252331".toColorInt()
        private val DARK_INLINE_CONTROL_SURFACE = "#2A2A3A".toColorInt()
        private val DARK_SIDEBAR_SURFACE = "#0D0D18".toColorInt()
        private val DARK_SIDEBAR_SELECTION = "#34343D".toColorInt()
        private val DARK_BACK_SURFACE = "#292A34".toColorInt()
        private val DARK_SURFACE_STROKE = "#2FFFFFFF".toColorInt()
        private val DARK_CONTROL_STROKE = "#33FFFFFF".toColorInt()
        private val DARK_CHIP_BG = "#1AFFFFFF".toColorInt()
        private val DARK_CHIP_ACTIVE_BG = "#CCFFFFFF".toColorInt()
        private const val CHIP_CORNER_RADIUS = 40f
        private const val CHIP_STROKE_ACTIVE_WIDTH = 4
        private const val CHIP_STROKE_LIGHT_WIDTH = 1
        private const val LIGHT_ALPHA_SEMITRANSPARENT = 210
        private const val LIGHT_ALPHA_MIN = 180
        private const val LIGHT_LUMINANCE_THRESHOLD = 0.7
        private const val DARK_SURFACE_LUMINANCE = 0.45
    }
}
