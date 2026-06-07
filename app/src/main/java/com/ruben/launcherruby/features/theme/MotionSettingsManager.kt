package com.ruben.launcherruby.features.theme
import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*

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
