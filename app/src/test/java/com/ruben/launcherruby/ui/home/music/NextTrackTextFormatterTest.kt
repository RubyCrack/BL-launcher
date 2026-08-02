package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.queue.NextTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextTrackTextFormatterTest {
    @Test
    fun titleAndArtistUseCompactDrivingFormat() {
        assertEquals(
            "Siguiente · Canción — Artista",
            NextTrackTextFormatter.format(NextTrack("Canción", "Artista"))
        )
    }

    @Test
    fun partialMetadataKeepsAvailableField() {
        assertEquals("Siguiente · Canción", NextTrackTextFormatter.format(NextTrack(" Canción ", "")))
        assertEquals("Siguiente · Artista", NextTrackTextFormatter.format(NextTrack("", " Artista ")))
    }

    @Test
    fun absentOrBlankMetadataProducesNoRow() {
        assertNull(NextTrackTextFormatter.format(null))
        assertNull(NextTrackTextFormatter.format(NextTrack(" ", " ")))
    }
}
