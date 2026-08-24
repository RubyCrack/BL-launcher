package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.view.View
import android.widget.TextView
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.views.AnimatedGradientView

class SettingsUiStyler(
    private val context: Context,
    private val profilePrefs: ProfilePrefsManager
) {
    private val controls = SettingsControlStyler(context, profilePrefs)
    private val hierarchy = SettingsHierarchyStyler(context, profilePrefs, controls)

    fun applyCommonTabStyle(root: View) {
        hierarchy.applyCommonTabStyle(root)
    }

    fun applyLightThemeContrast(root: View) {
        hierarchy.applyLightThemeContrast(root)
    }

    fun applySettingsChrome(
        animatedBackground: AnimatedGradientView,
        sidebarContainer: MaterialCardView,
        sidebar: View,
        sidebarSelection: View,
        backButton: TextView
    ) {
        controls.applySettingsChrome(
            animatedBackground,
            sidebarContainer,
            sidebar,
            sidebarSelection,
            backButton
        )
    }

    fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun isLightThemeActive(): Boolean =
        profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == "Light"

    fun createThemeBackground(active: Boolean, lightTheme: Boolean = isLightThemeActive()) = run {
        controls.createThemeBackground(active, lightTheme)
    }

    fun themeChipTextColor(active: Boolean, lightTheme: Boolean = isLightThemeActive()): Int {
        return controls.themeChipTextColor(active, lightTheme)
    }

    fun updateThemeChip(chip: TextView, theme: String, lightTheme: Boolean) {
        controls.updateThemeChip(chip, theme, lightTheme)
    }

    fun sectionTabTextColor(active: Boolean): Int {
        return controls.sectionTabTextColor(active)
    }

    fun featureTabBackgroundColor(active: Boolean): Int {
        return controls.featureTabBackgroundColor(active)
    }

    fun applySegmentOptionState(option: TextView, selected: Boolean, styleBackground: Boolean = false) {
        controls.applySegmentOptionState(option, selected, styleBackground)
    }

    fun applySectionTabState(tab: TextView, active: Boolean) {
        controls.applySectionTabState(tab, active)
    }
}
