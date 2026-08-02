package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.queue.NextTrack

object NextTrackTextFormatter {
    fun format(nextTrack: NextTrack?): String? {
        nextTrack ?: return null
        val title = nextTrack.title.trim()
        val artist = nextTrack.artist.trim()
        return when {
            title.isNotBlank() && artist.isNotBlank() -> "Siguiente · $title — $artist"
            title.isNotBlank() -> "Siguiente · $title"
            artist.isNotBlank() -> "Siguiente · $artist"
            else -> null
        }
    }
}
