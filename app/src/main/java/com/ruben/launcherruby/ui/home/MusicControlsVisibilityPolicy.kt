package com.ruben.launcherruby.ui.home

internal object MusicControlsVisibilityPolicy {
    fun shouldShow(
        isRadio: Boolean,
        isNativeRadioWithoutArtwork: Boolean,
        usesSkip: Boolean,
        suppressedBySpeed: Boolean
    ): Boolean = !suppressedBySpeed &&
        (!isRadio || usesSkip || isNativeRadioWithoutArtwork)
}
