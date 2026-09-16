package com.ruben.launcherruby.ui.settings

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
        themeName == "Light" && granted -> 0xFF176B35.toInt()
        themeName == "Light" -> 0xFFB3261E.toInt()
        granted -> 0xFF2DAE5A.toInt()
        else -> 0xFFE35A5A.toInt()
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
}
