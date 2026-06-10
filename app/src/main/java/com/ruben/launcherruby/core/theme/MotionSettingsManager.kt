package com.ruben.launcherruby.core.theme

object MotionSettingsManager {

    const val MODE_NORMAL = "normal"
    const val MODE_REDUCED = "reduced"
    const val MODE_OFF = "off"

    fun normalize(mode: String?): String =
        when (mode) {
            MODE_REDUCED -> MODE_REDUCED
            MODE_OFF -> MODE_OFF
            else -> MODE_NORMAL
        }

    fun allowsDecorativeMotion(mode: String?): Boolean =
        normalize(mode) == MODE_NORMAL

    fun allowsTouchFeedback(mode: String?): Boolean =
        normalize(mode) != MODE_OFF

    fun allowsScreenTransitions(mode: String?): Boolean =
        normalize(mode) != MODE_OFF
}
