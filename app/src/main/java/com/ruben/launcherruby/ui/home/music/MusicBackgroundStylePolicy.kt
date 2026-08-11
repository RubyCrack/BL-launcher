package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.prefs.Prefs

object MusicBackgroundStylePolicy {
    const val GRADIENT = "gradient"
    const val ARTWORK = "artwork"

    fun normalize(style: String): String =
        if (style.lowercase() == ARTWORK) ARTWORK else GRADIENT

    fun isArtworkEnabled(animatedMode: Int, style: String, hasBackdropView: Boolean): Boolean =
        animatedMode == Prefs.BG_MODE_MUSIC && normalize(style) == ARTWORK && hasBackdropView

    fun areCanvasControlsEnabled(animatedMode: Int, style: String, canvasEnabled: Boolean): Boolean =
        animatedMode == Prefs.BG_MODE_MUSIC && normalize(style) == GRADIENT && canvasEnabled
}
