package com.ruben.launcherruby.features.music

import android.graphics.Bitmap

data class MusicArtworkSource(
    val packageName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val revision: Long = 0L
)

data class MusicArtworkPublication(
    val source: MusicArtworkSource = MusicArtworkSource(),
    val state: MusicManager.MusicState = MusicManager.MusicState(),
    val artwork: Bitmap? = null
)
