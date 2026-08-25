package com.ruben.launcherruby.ui.common

import com.ruben.launcherruby.R

data class InAppAlertIconStyle(
    val iconRes: Int,
    val iconTint: Int?,
    val strokeTint: Int
)

/** Resolves only the manager-owned icons; caller-owned artwork keeps its original colors. */
object InAppAlertIconStyleResolver {
    fun resolve(iconRes: Int, priority: InAppAlertPriority): InAppAlertIconStyle {
        val (defaultIcon, tint, strokeTint) = when (priority) {
            InAppAlertPriority.ERROR -> Triple(R.drawable.ic_close, 0xFFFF5252.toInt(), 0x99FF5252.toInt())
            InAppAlertPriority.WARNING -> Triple(R.drawable.ic_warning, 0xFFFFB300.toInt(), 0x99FFB300.toInt())
            InAppAlertPriority.SUCCESS -> Triple(R.drawable.ic_check, 0xFF4CAF50.toInt(), 0x994CAF50.toInt())
            InAppAlertPriority.INFO -> Triple(R.drawable.ic_info_outline, 0xFFFFFFFF.toInt(), 0x4DFFFFFF.toInt())
        }
        return InAppAlertIconStyle(
            iconRes = if (iconRes != 0) iconRes else defaultIcon,
            iconTint = if (iconRes == 0) tint else null,
            strokeTint = strokeTint
        )
    }
}
