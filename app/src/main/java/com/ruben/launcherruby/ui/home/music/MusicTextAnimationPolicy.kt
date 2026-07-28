package com.ruben.launcherruby.ui.home.music

object MusicTextAnimationPolicy {

    fun shouldAnimate(
        previousText: String?,
        nextText: String,
        motionAllowed: Boolean,
        isPlaying: Boolean
    ): Boolean =
        previousText != null &&
            previousText != nextText &&
            motionAllowed &&
            isPlaying
}
