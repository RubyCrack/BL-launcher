package com.ruben.launcherruby.ui.common

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
import com.ruben.launcherruby.utils.ThemeManager

object AppSelectionDialogStyler {

    fun apply(binding: DialogAppSelectionBinding, themeName: String?) {
        val colors = ThemeManager.getThemeColors(themeName)
        val cardColor = Color.argb(
            CARD_ALPHA,
            Color.red(ThemeManager.dimColor(colors.primary, CARD_DIM_FACTOR)),
            Color.green(ThemeManager.dimColor(colors.primary, CARD_DIM_FACTOR)),
            Color.blue(ThemeManager.dimColor(colors.primary, CARD_DIM_FACTOR))
        )
        val strokeColor = Color.argb(
            STROKE_ALPHA,
            Color.red(colors.accent),
            Color.green(colors.accent),
            Color.blue(colors.accent)
        )

        binding.root.setCardBackgroundColor(cardColor)
        binding.root.strokeColor = strokeColor
        binding.dialogAnimatedBackground.setColores(
            ThemeManager.dimColor(colors.primary, BACKGROUND_PRIMARY_DIM),
            ThemeManager.dimColor(colors.secondary, BACKGROUND_SECONDARY_DIM)
        )
        binding.txtDialogTitle.setTextColor(Color.WHITE)
        binding.dialogDivider.setBackgroundColor(strokeColor)
    }

    fun prepareWindow(window: Window?) {
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private const val CARD_ALPHA = 238
    private const val STROKE_ALPHA = 170
    private const val CARD_DIM_FACTOR = 0.35f
    private const val BACKGROUND_PRIMARY_DIM = 0.5f
    private const val BACKGROUND_SECONDARY_DIM = 0.35f
}
