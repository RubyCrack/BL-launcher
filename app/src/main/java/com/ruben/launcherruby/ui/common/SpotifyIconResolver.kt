package com.ruben.launcherruby.ui.common

import androidx.annotation.DrawableRes
import com.ruben.launcherruby.R

/** Selects the bundled Spotify mark for a supported package and launcher theme. */
internal object SpotifyIconResolver {
    @DrawableRes
    fun drawableFor(packageName: String, themeName: String): Int? {
        if (packageName != SPOTIFY_PACKAGE && packageName != SPOTIFY_LITE_PACKAGE) return null
        return when (themeName) {
            "Light" -> R.drawable.ic_spotify_light
            "Sky Glass" -> R.drawable.ic_spotify_sky_glass
            "Rose Dusk" -> R.drawable.ic_spotify_rose_dusk
            "Arctic Drive" -> R.drawable.ic_spotify_arctic_drive
            "Emerald Night" -> R.drawable.ic_spotify_emerald_night
            "Midnight Drive" -> R.drawable.ic_spotify_midnight_drive
            "Sport Red" -> R.drawable.ic_spotify_sport_red
            "Cyber Purple" -> R.drawable.ic_spotify_cyber_purple
            else -> R.drawable.ic_spotify_dark
        }
    }

    private const val SPOTIFY_PACKAGE = "com.spotify.music"
    private const val SPOTIFY_LITE_PACKAGE = "com.spotify.lite"
}
