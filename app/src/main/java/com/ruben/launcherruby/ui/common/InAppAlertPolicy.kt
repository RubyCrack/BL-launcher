package com.ruben.launcherruby.ui.common

import androidx.annotation.DrawableRes
import com.ruben.launcherruby.R

/** Keeps transient driving feedback useful without allowing weaker messages to hide warnings. */
enum class InAppAlertPriority {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

data class InAppAlertIconStyle(
    @param:DrawableRes val iconRes: Int,
    val iconTint: Int?,
    val strokeTint: Int
)

object InAppAlertPolicy {
    fun shouldReplace(
        activePriority: InAppAlertPriority?,
        incomingPriority: InAppAlertPriority
    ): Boolean = activePriority == null || incomingPriority.ordinal >= activePriority.ordinal

    /** Resolves only the manager-owned icons; caller-owned artwork keeps its original colors. */
    fun resolveIconStyle(iconRes: Int, priority: InAppAlertPriority): InAppAlertIconStyle {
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
