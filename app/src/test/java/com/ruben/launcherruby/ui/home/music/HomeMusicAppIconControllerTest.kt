package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicAppIconControllerTest {

    @Test
    fun spotifyThemeRefreshReplacesTheLogoWithoutAnotherMusicPackageEmission() {
        val port = FakePort()
        var theme = "Dark"
        val controller = HomeMusicAppIconController(
            port = port,
            onDefaultIconRendered = port::recordDefaultTheme,
            currentTheme = { theme }
        )

        controller.render("com.spotify.music")
        controller.refreshTheme(theme)
        theme = "Light"
        controller.refreshTheme(theme)

        assertEquals(listOf(R.drawable.ic_spotify_dark, R.drawable.ic_spotify_light), port.spotifyResources)
        assertTrue(port.loadRequests.isEmpty())
        assertEquals(1, port.cancelCount)
        assertEquals(0, port.defaultIconCount)
    }

    @Test
    fun themeRefreshDoesNotCancelAnUnrelatedPendingAppIconLoad() {
        val port = FakePort()
        var theme = "Dark"
        val packageName = "com.example.player"
        val controller = HomeMusicAppIconController(
            port = port,
            onDefaultIconRendered = port::recordDefaultTheme,
            currentTheme = { theme }
        )

        controller.render(packageName)
        theme = "Light"
        controller.refreshTheme(theme)
        port.cachedPackages += packageName
        port.complete(packageName, loaded = true)

        assertEquals(listOf(packageName), port.loadRequests)
        assertEquals(1, port.cancelCount)
        assertEquals(listOf(packageName, packageName), port.renderAttempts)
        assertEquals(1, port.defaultIconCount)
    }

    @Test
    fun blankPackageCancelsPendingLoadAndRestoresDefaultIcon() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.music")
        controller.render("")

        assertEquals(2, port.cancelCount)
        assertEquals(2, port.defaultIconCount)
        assertEquals(1, port.defaultThemeCount)
    }

    @Test
    fun cachedPackageRendersImmediatelyWithoutStartingLoad() {
        val port = FakePort(cachedPackages = mutableSetOf("com.example.music"))
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.music")

        assertEquals(listOf("com.example.music"), port.renderAttempts)
        assertTrue(port.loadRequests.isEmpty())
    }

    @Test
    fun staleLoadCannotReplaceNewerPackage() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.first")
        controller.render("com.example.second")
        port.cachedPackages += "com.example.first"
        port.complete("com.example.first", loaded = true)

        assertEquals(
            listOf("com.example.first", "com.example.second"),
            port.renderAttempts
        )
        assertFalse(port.renderAttempts.drop(2).contains("com.example.first"))
    }

    @Test
    fun failedLoadAllowsSamePackageToRetry() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.missing")
        port.complete("com.example.missing", loaded = false)
        controller.render("com.example.missing")

        assertEquals(2, port.loadRequests.count { it == "com.example.missing" })
        assertEquals(3, port.defaultIconCount)
        assertEquals(1, port.defaultThemeCount)
    }

    @Test
    fun destroyCancelsPendingLoadAndRejectsItsCallback() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.music")
        controller.onDestroy()
        port.cachedPackages += "com.example.music"
        port.complete("com.example.music", loaded = true)

        assertEquals(2, port.cancelCount)
        assertEquals(listOf("com.example.music"), port.renderAttempts)
    }

    @Test
    fun renderWithSamePackageUpdatesSpotifyLogoWhenThemeChanges() {
        val port = FakePort()
        var theme = "Dark"
        val controller = HomeMusicAppIconController(
            port = port,
            onDefaultIconRendered = port::recordDefaultTheme,
            currentTheme = { theme }
        )

        controller.render("com.spotify.music")
        theme = "Sport Red"
        controller.render("com.spotify.music")

        assertEquals(listOf(R.drawable.ic_spotify_dark, R.drawable.ic_spotify_sport_red), port.spotifyResources)
        assertTrue(port.loadRequests.isEmpty())
        assertEquals(1, port.cancelCount)
    }

    @Test
    fun changingFromSpotifyToUncachedAppShowsNeutralIconUntilLoadCompletes() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)
        val packageName = "com.example.radio"

        controller.render("com.spotify.music")
        assertEquals("spotify", port.displayedIcon)
        controller.render(packageName)

        assertEquals("default", port.displayedIcon)
        assertEquals(0, port.defaultThemeCount)
        assertEquals(listOf(packageName), port.loadRequests)

        port.cachedPackages += packageName
        port.complete(packageName, loaded = true)
        assertEquals(packageName, port.displayedIcon)
        assertEquals(0, port.defaultThemeCount)
    }

    private class FakePort(
        val cachedPackages: MutableSet<String> = mutableSetOf()
    ) : HomeMusicAppIconPort {
        val renderAttempts = mutableListOf<String>()
        val loadRequests = mutableListOf<String>()
        val spotifyResources = mutableListOf<Int>()
        private val callbacks = mutableMapOf<String, (Boolean) -> Unit>()
        var cancelCount = 0
        var defaultIconCount = 0
        var defaultThemeCount = 0
        var displayedIcon = "default"

        override fun renderCached(packageName: String): Boolean {
            renderAttempts += packageName
            return (packageName in cachedPackages).also { if (it) displayedIcon = packageName }
        }

        override fun load(packageName: String, onLoaded: (Boolean) -> Unit) {
            loadRequests += packageName
            callbacks[packageName] = onLoaded
        }

        override fun cancelPending() {
            cancelCount++
        }

        override fun renderDefault() {
            defaultIconCount++
            displayedIcon = "default"
        }

        override fun renderThemedSpotify(resourceId: Int) {
            spotifyResources += resourceId
            displayedIcon = "spotify"
        }

        fun recordDefaultTheme() {
            defaultThemeCount++
        }

        fun complete(packageName: String, loaded: Boolean) {
            callbacks.getValue(packageName)(loaded)
        }
    }
}
