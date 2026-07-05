package com.ruben.launcherruby.ui.home.music

internal object MusicControlsVisibilityPolicy {
    fun shouldShow(
        isRadio: Boolean,
        isNativeRadioWithoutArtwork: Boolean,
        usesSkip: Boolean
    ): Boolean = !isRadio || usesSkip || isNativeRadioWithoutArtwork
}
