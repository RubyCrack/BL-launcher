package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicModeControlsPolicyTest {

    @Test
    fun spotifyReservesBothControlsWhileCapabilitiesArePending() {
        assertEquals(
            MusicModeControlsPolicy.Presentation(
                showShuffle = true,
                enableShuffle = false,
                showRepeat = true,
                enableRepeat = false
            ),
            MusicModeControlsPolicy.resolve(
                packageName = "com.spotify.music",
                isRadio = false,
                supportsShuffle = false,
                supportsRepeat = false
            )
        )
    }

    @Test
    fun spotifyEnablesControlsWhenSessionPublishesCapabilities() {
        assertEquals(
            MusicModeControlsPolicy.Presentation(true, true, true, true),
            MusicModeControlsPolicy.resolve("com.spotify.music", false, true, true)
        )
    }

    @Test
    fun otherMusicSourcesFollowPublishedCapabilities() {
        assertEquals(
            MusicModeControlsPolicy.Presentation(true, true, false, false),
            MusicModeControlsPolicy.resolve("org.example.player", false, true, false)
        )
    }

    @Test
    fun radioNeverShowsMusicModes() {
        assertEquals(
            MusicModeControlsPolicy.Presentation(false, false, false, false),
            MusicModeControlsPolicy.resolve("com.spotify.music", true, true, true)
        )
    }

    @Test
    fun nonClassicSpotifyFollowsPublishedCapabilitiesWithoutReservingSlots() {
        assertEquals(
            MusicModeControlsPolicy.Presentation(false, false, false, false),
            MusicModeControlsPolicy.resolve(
                packageName = "com.spotify.music",
                isRadio = false,
                supportsShuffle = false,
                supportsRepeat = false,
                useClassicPresentation = false
            )
        )
    }
}
