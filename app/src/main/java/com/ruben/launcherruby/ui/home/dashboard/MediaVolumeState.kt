package com.ruben.launcherruby.ui.home.dashboard

import kotlin.math.roundToInt

data class MediaVolumeState(
    val current: Int,
    val maximum: Int,
    val percent: Int
) {
    companion object {
        fun normalize(current: Int, maximum: Int): MediaVolumeState {
            val safeMaximum = maximum.coerceAtLeast(1)
            val safeCurrent = current.coerceIn(0, safeMaximum)
            val percent = (safeCurrent * 100f / safeMaximum).roundToInt()
            return MediaVolumeState(safeCurrent, safeMaximum, percent)
        }
    }
}
