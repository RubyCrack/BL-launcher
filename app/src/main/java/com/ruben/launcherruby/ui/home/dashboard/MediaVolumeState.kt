package com.ruben.launcherruby.ui.home.dashboard

data class MediaVolumeState(
    val current: Int,
    val maximum: Int,
) {
    companion object {
        fun normalize(current: Int, maximum: Int): MediaVolumeState {
            val safeMaximum = maximum.coerceAtLeast(1)
            val safeCurrent = current.coerceIn(0, safeMaximum)
            return MediaVolumeState(safeCurrent, safeMaximum)
        }
    }
}
