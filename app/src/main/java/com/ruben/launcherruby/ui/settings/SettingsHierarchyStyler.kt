package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.children
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager

internal class SettingsHierarchyStyler(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager,
    private val controls: SettingsControlStyler
) {
    fun applyCommonTabStyle(root: View) {
        normalizeDirectBlocks(root)
        normalizeSettingsControls(root)
    }

    fun applyLightThemeContrast(root: View) {
        adjustLightThemeContrast(root, preserveSurfaceText = false)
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
            child.background = controls.settingsCardBackground()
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
        controls.normalizeSettingsControl(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                normalizeSettingsControls(view.getChildAt(index))
            }
        }
    }

    private fun adjustLightThemeContrast(view: View, preserveSurfaceText: Boolean) {
        controls.applyContrastControlStyles(view)
        adjustLightThemeDivider(view)
        when (view) {
            is TextView -> adjustLightThemeText(view, preserveSurfaceText)
            is ViewGroup -> {
                val preserveChildText = controls.backgroundColor(view)?.let {
                    ThemeManager.luminance(it) < DARK_SURFACE_LUMINANCE
                } ?: preserveSurfaceText
                for (index in 0 until view.childCount) {
                    val child = view.getChildAt(index)
                    // Cached tabs are styled by their host, including when the theme changes.
                    if (child.getTag(R.id.tag_settings_tab_style_owner) != true) {
                        adjustLightThemeContrast(child, preserveChildText)
                    }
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
            controls.applySectionTabState(textView, textView.isSelected)
            return
        }
        if (textView.tag == SETTINGS_PERMISSION_GRANTED_TAG || textView.tag == SETTINGS_PERMISSION_PENDING_TAG) {
            val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
            val color = SettingsPalettePolicy.permissionStatusColor(themeName, textView.tag == SETTINGS_PERMISSION_GRANTED_TAG)
            controls.applyManagedTextColor(textView, color)
            controls.applyPermissionStatusBackground(textView, themeName, color)
            return
        }
        if (textView.tag == TAG_DANGER_TEXT) {
            controls.applyManagedTextColor(
                textView,
                SettingsPalettePolicy.dangerColor(
                    profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
                )
            )
            return
        }
        if (isLightThemeActive() && preserveSurfaceText) return
        if (textView.background != null) return

        val actual = textView.currentTextColor
        val alpha = Color.alpha(actual)
        if (isLightThemeActive()) {
            if (ThemeManager.luminance(actual) < LIGHT_LUMINANCE_THRESHOLD) return
            val palette = activePalette() ?: return
            val base = if (alpha < LIGHT_ALPHA_SEMITRANSPARENT) {
                palette.textSecondary
            } else {
                palette.textPrimary
            }
            controls.applyManagedTextColor(
                textView,
                Color.argb(
                    alpha.coerceAtLeast(LIGHT_ALPHA_MIN),
                    Color.red(base),
                    Color.green(base),
                    Color.blue(base)
                )
            )
        } else if (isManagedLightTextColor(actual)) {
            controls.applyManagedTextColor(textView, Color.argb(alpha, 255, 255, 255))
        }
    }

    private fun isManagedLightTextColor(color: Int): Boolean {
        val palette = SettingsPalettePolicy.forTheme("Light") ?: return false
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        return (red == Color.red(palette.textPrimary) && green == Color.green(palette.textPrimary) && blue == Color.blue(palette.textPrimary)) ||
            (red == Color.red(palette.textSecondary) && green == Color.green(palette.textSecondary) && blue == Color.blue(palette.textSecondary))
    }

    private fun adjustLightThemeDivider(view: View) {
        val layoutParams = view.layoutParams ?: return
        if (layoutParams.height == 1 || layoutParams.width == 1) {
            controls.styleDivider(view, isLightThemeActive())
        }
    }

    private fun activePalette(): SettingsPalette? =
        SettingsPalettePolicy.forTheme(
            profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        )

    private fun isLightThemeActive(): Boolean =
        profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == "Light"

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        private const val TAG_SECTION_TAB = "settings_section_tab"
        private const val TAG_SUBTAB_BAR = "settings_subtab_bar"
        private const val TAG_KEEP_LIGHT_TEXT = "settings_keep_light_text"
        private const val TAG_DANGER_TEXT = "settings_danger_text"
        private const val LIGHT_ALPHA_SEMITRANSPARENT = 210
        private const val LIGHT_ALPHA_MIN = 180
        private const val LIGHT_LUMINANCE_THRESHOLD = 0.7
        private const val DARK_SURFACE_LUMINANCE = 0.45
    }
}
