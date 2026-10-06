package com.ruben.launcherruby.ui.common

import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyIconResolverTest {
    @Test
    fun resolvesEveryLauncherThemeForBothSpotifyPackages() {
        val expected = mapOf(
            "Light" to R.drawable.ic_spotify_light,
            "Dark" to R.drawable.ic_spotify_dark,
            "Sky Glass" to R.drawable.ic_spotify_sky_glass,
            "Rose Dusk" to R.drawable.ic_spotify_rose_dusk,
            "Arctic Drive" to R.drawable.ic_spotify_arctic_drive,
            "Emerald Night" to R.drawable.ic_spotify_emerald_night,
            "Midnight Drive" to R.drawable.ic_spotify_midnight_drive,
            "Sport Red" to R.drawable.ic_spotify_sport_red,
            "Cyber Purple" to R.drawable.ic_spotify_cyber_purple
        )

        expected.forEach { (theme, resource) ->
            assertEquals(resource, SpotifyIconResolver.drawableFor("com.spotify.music", theme))
            assertEquals(resource, SpotifyIconResolver.drawableFor("com.spotify.lite", theme))
        }
    }

    @Test
    fun unknownThemesUseDarkAndUnknownPackagesDoNotResolve() {
        assertEquals(
            R.drawable.ic_spotify_dark,
            SpotifyIconResolver.drawableFor("com.spotify.music", "future theme")
        )
        assertNull(SpotifyIconResolver.drawableFor("com.example.player", "Dark"))
    }
}
