package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsTabHostControllerTest {

    private fun newHost(capacity: Int): Pair<SettingsTabHostController, FrameLayout> {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        val host = SettingsTabHostController(context, profiles, SettingsUiStyler(context, profiles), cacheCapacity = capacity)
        return host to FrameLayout(context)
    }

    @Test fun leastRecentlyUsedTabIsEvictedAtCapacity() {
        val (host, container) = newHost(capacity = 2)
        val inits = mutableListOf<String>()
        try {
            host.show(container, "appearance", R.layout.tab_general_about) { inits += "appearance" }
            host.show(container, "music", R.layout.tab_general_about) { inits += "music" }
            host.show(container, "health", R.layout.tab_general_about) { inits += "health" }
            host.show(container, "appearance", R.layout.tab_general_about) { inits += "appearance-2" }

            assertEquals(listOf("appearance", "music", "health", "appearance-2"), inits)
        } finally {
            host.clear()
        }
    }

    @Test fun cacheHitRefreshesRecency() {
        val (host, container) = newHost(capacity = 2)
        val inits = mutableListOf<String>()
        try {
            host.show(container, "appearance", R.layout.tab_general_about) { inits += "appearance" }
            host.show(container, "music", R.layout.tab_general_about) { inits += "music" }
            host.show(container, "appearance", R.layout.tab_general_about) { inits += "appearance-hit" }
            host.show(container, "health", R.layout.tab_general_about) { inits += "health" }
            host.show(container, "appearance", R.layout.tab_general_about) { inits += "appearance-still-cached" }

            assertEquals(listOf("appearance", "music", "health"), inits)
        } finally {
            host.clear()
        }
    }

    @Test fun explicitInvalidationPreventsStaleEviction() {
        val (host, container) = newHost(capacity = 2)
        val inits = mutableListOf<String>()
        try {
            host.show(container, "wifi", R.layout.tab_general_about) { inits += "wifi" }
            host.show(container, "music", R.layout.tab_general_about) { inits += "music" }
            host.invalidate("wifi")
            host.show(container, "health", R.layout.tab_general_about) { inits += "health" }
            host.show(container, "music", R.layout.tab_general_about) { inits += "music-still-cached" }

            assertEquals(listOf("wifi", "music", "health"), inits)
        } finally {
            host.clear()
        }
    }

    @Test fun nestedChildTabJobIsNotClobberedWhenOuterOnShowReturns() {
        val (host, container) = newHost(capacity = 4)
        val childContainer = FrameLayout(container.context)
        val childJob = Job()
        val outerJob = Job()
        try {
            host.show(
                container = container,
                cacheKey = "outer",
                layoutRes = R.layout.tab_general_about,
                onShow = {
                    host.show(
                        container = childContainer,
                        cacheKey = "child",
                        layoutRes = R.layout.tab_general_about,
                        onShow = { childJob },
                        init = {}
                    )
                    outerJob
                },
                init = {}
            )

            assertTrue(childJob.isActive)
            assertFalse(childJob.isCancelled)

            host.cancelActiveJob()
            assertTrue(childJob.isCancelled)
        } finally {
            host.clear()
            outerJob.cancel()
        }
    }

    @Test fun cachedTabSkipsRedundantContrastPassUntilThemeChanges() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        profiles.putString(Prefs.Key.UI_THEME, "Dark")
        val styler = spyk(SettingsUiStyler(context, profiles))
        val host = SettingsTabHostController(context, profiles, styler, cacheCapacity = 2)
        val container = FrameLayout(context)
        try {
            host.show(container, "about", R.layout.tab_general_about) {}
            host.show(container, "other", R.layout.tab_general_about) {}
            host.show(container, "about", R.layout.tab_general_about) {}
            host.show(container, "other", R.layout.tab_general_about) {}

            // Each tab styled once on first show, skipped on cache hits.
            verify(exactly = 2) { styler.applyLightThemeContrast(any()) }

            profiles.putString(Prefs.Key.UI_THEME, "Light")
            host.show(container, "about", R.layout.tab_general_about) {}

            // Theme change re-styles both cached tabs once; showing "about" again skips re-styling.
            verify(exactly = 4) { styler.applyLightThemeContrast(any()) }
            host.show(container, "about", R.layout.tab_general_about) {}
            verify(exactly = 4) { styler.applyLightThemeContrast(any()) }
        } finally {
            host.clear()
        }
    }
}
