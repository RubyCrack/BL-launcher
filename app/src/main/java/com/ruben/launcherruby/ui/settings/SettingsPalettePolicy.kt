package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.theme.ThemeManager

internal const val SETTINGS_PERMISSION_GRANTED_TAG = "settings_permission_granted"
internal const val SETTINGS_PERMISSION_PENDING_TAG = "settings_permission_pending"

data class SettingsPalette(
    val backgroundPrimary: Int,
    val backgroundSecondary: Int,
    val cardSurface: Int,
    val cardStroke: Int,
    val controlSurface: Int,
    val selectedSurface: Int,
    val sidebarSurface: Int,
    val sidebarSelection: Int,
    val backSurface: Int,
    val textPrimary: Int,
    val textSecondary: Int
)

data class SettingsOptionStyle(
    val textColor: Int,
    val alpha: Float
)

data class DarkThemeChrome(
    val sidebarSurface: Int,
    val sidebarSelection: Int,
    val backSurface: Int,
    val cardSurface: Int,
    val controlSurface: Int,
    val cardStroke: Int,
    val accentStroke: Int
)

object SettingsPalettePolicy {
    private val LIGHT = SettingsPalette(
        backgroundPrimary = 0xFFD0D7E0.toInt(),
        backgroundSecondary = 0xFFBEC8D3.toInt(),
        cardSurface = 0xFFD9E0E8.toInt(),
        cardStroke = 0xFFAAB5C2.toInt(),
        controlSurface = 0xFFC8D1DC.toInt(),
        selectedSurface = 0xFFB4C0CD.toInt(),
        sidebarSurface = 0xFF30323B.toInt(),
        sidebarSelection = 0xFF565963.toInt(),
        backSurface = 0xFF454852.toInt(),
        textPrimary = 0xFF252936.toInt(),
        textSecondary = 0xFF4F5664.toInt()
    )

    fun forTheme(themeName: String?): SettingsPalette? =
        LIGHT.takeIf { themeName == "Light" }

    fun permissionStatusColor(themeName: String?, granted: Boolean): Int = when {
        themeName == "Light" && granted -> 0xFF245F50.toInt()
        themeName == "Light" -> 0xFF9B1C16.toInt()
        granted -> 0xFF9DD9BE.toInt()
        else -> 0xFFF27171.toInt()
    }

    fun permissionStatusBackgroundColor(themeName: String?, foreground: Int): Int {
        val alpha = if (themeName == "Light") 24 else 32
        return (alpha shl 24) or (foreground and 0x00FFFFFF)
    }

    fun dangerColor(themeName: String?): Int =
        if (themeName == "Light") 0xFFB3261E.toInt() else 0xFFE35A5A.toInt()

    fun pressedFeedbackColor(themeName: String?): Int =
        if (themeName == "Light") 0x1A252936 else 0x1FFFFFFF

    fun segmentOptionStyle(themeName: String?, selected: Boolean): SettingsOptionStyle {
        val palette = forTheme(themeName)
        val textColor = when {
            palette != null && selected -> palette.textPrimary
            palette != null -> palette.textSecondary
            selected -> 0xFF000000.toInt()
            else -> 0xBBFFFFFF.toInt()
        }
        return SettingsOptionStyle(textColor = textColor, alpha = 1f)
    }

    fun darkChrome(themeName: String?): DarkThemeChrome {
        val colors = ThemeManager.getThemeColors(themeName)
        return DarkThemeChrome(
            sidebarSurface = blendRgb(0xFF0E1117.toInt(), colors.primary, 0.22f),
            sidebarSelection = blendRgb(0xFF232934.toInt(), colors.primary, 0.22f),
            backSurface = blendRgb(0xFF232934.toInt(), colors.primary, 0.22f),
            cardSurface = blendRgb(0xFF171B22.toInt(), colors.primary, 0.16f),
            controlSurface = blendRgb(0xFF141820.toInt(), colors.primary, 0.14f),
            cardStroke = 0x20FFFFFF,
            accentStroke = blendRgb(0xFFFFFFFF.toInt(), colors.accent, 0.55f)
        )
    }

    private fun blendRgb(base: Int, tint: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (((base ushr 16) and 0xFF) * inv + ((tint ushr 16) and 0xFF) * ratio + 0.5f).toInt().coerceIn(0, 255)
        val g = (((base ushr 8) and 0xFF) * inv + ((tint ushr 8) and 0xFF) * ratio + 0.5f).toInt().coerceIn(0, 255)
        val b = ((base and 0xFF) * inv + (tint and 0xFF) * ratio + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
