package com.ruben.launcherruby.ui.home.music

object MusicModeControlsPolicy {
    data class Presentation(
        val showShuffle: Boolean,
        val enableShuffle: Boolean,
        val showRepeat: Boolean,
        val enableRepeat: Boolean
    )

    fun resolve(
        packageName: String,
        isRadio: Boolean,
        supportsShuffle: Boolean,
        supportsRepeat: Boolean
    ): Presentation {
        if (isRadio) return Presentation(false, false, false, false)

        val isSpotify = packageName == SPOTIFY_PACKAGE
        return Presentation(
            showShuffle = isSpotify || supportsShuffle,
            enableShuffle = supportsShuffle,
            showRepeat = isSpotify || supportsRepeat,
            enableRepeat = supportsRepeat
        )
    }

    private const val SPOTIFY_PACKAGE = "com.spotify.music"
}
