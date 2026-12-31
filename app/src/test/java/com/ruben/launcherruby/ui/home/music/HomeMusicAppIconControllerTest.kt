package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicAppIconControllerTest {

    @Test fun failedIconRetriesOnceEvenIfClockIsSlightlyBehindDelay() {
        val port = FakePort()
        var now = 0L
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme, nowMs = { now })
        controller.render("player")
        port.complete("player", loaded = false)
        assertEquals(30_000L, port.scheduledRetryDelayMs)
        controller.render("player")
        assertEquals(1, port.loadRequests.size)
        // Even if elapsed time rounds just below 30_000ms when the timer fires, the retry must run.
        now = 29_999L
        port.fireRetry()
        assertEquals(2, port.loadRequests.size)
        port.complete("player", loaded = false)
        assertNull(port.pendingRetry)
        controller.onDestroy()
    }

    @Test fun pausedRetryResumesRemainingDelayAndCooldownAllowsOnlyOneAutoRetry() {
        val port = FakePort()
        var now = 0L
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme, nowMs = { now })
        controller.render("player")
        port.complete("player", loaded = false)
        now = 10_000L
        controller.pausePresentation()
        assertNull(port.pendingRetry)
        controller.resumePresentation("player")
        assertEquals(20_000L, port.scheduledRetryDelayMs)
        // Returning after cooldown consumes the single automatic retry.
        now = 35_000L
        controller.render("player")
        assertEquals(2, port.loadRequests.size)
        port.complete("player", loaded = false)
        assertNull(port.pendingRetry)
        controller.onDestroy()
    }

    @Test fun failureAfterPauseDoesNotRenderOrScheduleUntilHomeReturns() {
        val port = FakePort()
        var now = 0L
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme, nowMs = { now })
        controller.render("player")
        controller.pausePresentation()
        now = 5_000L
        port.complete("player", loaded = false)

        assertNull(port.pendingRetry)
        assertEquals(1, port.defaultIconCount)
        assertEquals(0, port.defaultThemeCount)

        now = 15_000L
        controller.resumePresentation("player")
        assertEquals(1, port.defaultThemeCount)
        assertEquals(20_000L, port.scheduledRetryDelayMs)
        controller.pausePresentation()
        now = 40_000L
        controller.resumePresentation("player")
        assertEquals(0L, port.scheduledRetryDelayMs)
        port.fireRetry()
        assertEquals(listOf("player", "player"), port.loadRequests)
    }

    @Test fun successAfterPauseDoesNotReplaceNewPackageWhenHomeReturns() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)
        controller.render("previous")
        controller.pausePresentation()
        port.cachedPackages += setOf("previous", "current")
        port.complete("previous", loaded = true)
        assertEquals("default", port.displayedIcon)

        controller.resumePresentation("current")
        assertEquals("current", port.displayedIcon)
        assertEquals(listOf("previous", "current"), port.renderAttempts)
        assertNull(port.pendingRetry)
    }

    @Test fun pausedSuccessConsumesTheLoadedIconOnceAfterCacheTrim() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)
        controller.render("player")
        controller.pausePresentation()
        port.loadedOnce = "player"
        port.complete("player", loaded = true)

        controller.resumePresentation("player")

        assertEquals("player", port.displayedIcon)
        assertEquals(listOf("player", "player"), port.renderAttempts)
        assertEquals(listOf("player"), port.loadRequests)
        assertNull(port.pendingRetry)
    }

    @Test fun trimmedCacheAfterPausedSuccessReloadsWithoutCooldown() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)
        controller.render("player")
        controller.pausePresentation()
        port.complete("player", loaded = true)
        assertEquals(1, port.loadRequests.size)

        controller.resumePresentation("player")
        assertEquals(listOf("player", "player"), port.loadRequests)
        assertNull(port.pendingRetry)
    }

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
    fun failedLoadRetriesAfterCooldownOrWhenPackageChanges() {
        val port = FakePort()
        var now = 0L
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme, nowMs = { now })

        controller.render("com.example.missing")
        port.complete("com.example.missing", loaded = false)
        controller.render("com.example.missing")
        assertEquals(1, port.loadRequests.size)
        now = 30_000L
        controller.render("com.example.missing")

        assertEquals(2, port.loadRequests.count { it == "com.example.missing" })
        // Retry keeps the already-rendered default icon instead of flashing/resetting it.
        assertEquals(2, port.defaultIconCount)
        assertEquals(1, port.defaultThemeCount)
        controller.render("com.example.other")
        assertEquals("com.example.other", port.loadRequests.last())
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
        var loadedOnce: String? = null
        var scheduledRetryDelayMs: Long? = null
        var pendingRetry: (() -> Unit)? = null

        override fun renderCached(packageName: String): Boolean {
            renderAttempts += packageName
            val loaded = loadedOnce == packageName
            if (loaded) loadedOnce = null
            return (packageName in cachedPackages || loaded).also { if (it) displayedIcon = packageName }
        }

        override fun load(packageName: String, onLoaded: (Boolean) -> Unit) {
            loadRequests += packageName
            callbacks[packageName] = onLoaded
        }

        override fun cancelPending() {
            cancelCount++
        }

        override fun scheduleRetry(delayMs: Long, onRetry: () -> Unit) {
            scheduledRetryDelayMs = delayMs
            pendingRetry = onRetry
        }

        override fun cancelRetry() {
            scheduledRetryDelayMs = null
            pendingRetry = null
        }

        fun fireRetry() {
            val retry = requireNotNull(pendingRetry)
            pendingRetry = null
            retry()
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
