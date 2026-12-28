package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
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

    @Test fun cachedSubtabsKeepSelectionAndRetintThroughTheirOwner() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        profiles.putString(Prefs.Key.UI_THEME, "Dark")
        val styler = SettingsUiStyler(context, profiles)
        val host = SettingsTabHostController(context, profiles, styler)
        val container = FrameLayout(context)
        try {
            host.show(container, "theme", R.layout.tab_appearance_theme) {
                it.findViewById<TextView>(R.id.tabVisualTheme).isSelected = true
            }
            val selected = container.findViewById<TextView>(R.id.tabVisualTheme)
            val unselected = container.findViewById<TextView>(R.id.tabLightDarkMode)
            val darkTint = selected.backgroundTintList!!.defaultColor

            profiles.putString(Prefs.Key.UI_THEME, "Light")
            styler.applyLightThemeContrast(container)
            assertEquals(darkTint, selected.backgroundTintList!!.defaultColor)
            host.refreshThemeIfChanged()
            assertNotEquals(darkTint, selected.backgroundTintList!!.defaultColor)
            assertEquals(styler.featureTabBackgroundColor(true), selected.backgroundTintList!!.defaultColor)
            assertEquals(styler.featureTabBackgroundColor(false), unselected.backgroundTintList!!.defaultColor)
            assertEquals(styler.sectionTabTextColor(true), selected.currentTextColor)
            assertTrue(selected.isSelected)
            assertFalse(unselected.isSelected)

            host.show(container, "about", R.layout.tab_general_about) {}
            profiles.putString(Prefs.Key.UI_THEME, "Dark")
            host.refreshThemeIfChanged()
            assertEquals(darkTint, selected.backgroundTintList!!.defaultColor)
        } finally {
            host.clear()
        }
    }

    @Test fun switchingLightToDarkRestoresCardTextInsideCachedTabsAndDirectRoots() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        profiles.putString(Prefs.Key.UI_THEME, "Light")
        val styler = SettingsUiStyler(context, profiles)
        val host = SettingsTabHostController(context, profiles, styler)
        val container = FrameLayout(context)
        val directCard = android.widget.LinearLayout(context).apply {
            setBackgroundResource(R.drawable.bg_settings_card)
        }
        val directText = TextView(context).apply { setTextColor(android.graphics.Color.WHITE) }
        directCard.addView(directText)
        try {
            host.show(container, "about", R.layout.tab_general_about) {}
            styler.applyLightThemeContrast(directCard)
            val lightText = directText.currentTextColor
            assertNotEquals(android.graphics.Color.WHITE, lightText)

            profiles.putString(Prefs.Key.UI_THEME, "Dark")
            host.refreshThemeIfChanged()
            styler.applyLightThemeContrast(directCard)
            assertEquals(android.graphics.Color.WHITE, directText.currentTextColor)
        } finally {
            host.clear()
        }
    }

    @Test fun cyclingNestedSubtabsDoesNotEvictVisibleParentTab() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        val styler = SettingsUiStyler(context, profiles)
        val host = SettingsTabHostController(context, profiles, styler, cacheCapacity = 3)
        val outer = FrameLayout(context)
        try {
            lateinit var inner: FrameLayout
            host.show(
                container = outer,
                cacheKey = "appearance_display",
                layoutRes = R.layout.tab_appearance_display,
                onShow = { view ->
                    inner = view.findViewById(R.id.displayContent)
                    host.show(inner, "disp_bright", R.layout.tab_display_brightness) {}
                    null
                },
                init = {}
            )
            val parentHost = outer.getChildAt(0)
            host.show(inner, "disp_noche", R.layout.tab_display_noche) {}
            host.show(inner, "disp_screen", R.layout.tab_display_screen) {}
            // 4th tap re-opens the evicted first subtab; parent must remain attached and tagged.
            host.show(inner, "disp_bright", R.layout.tab_display_brightness) {}

            assertSame(parentHost, outer.getChildAt(0))
            assertEquals(true, parentHost.getTag(R.id.tag_settings_tab_style_owner))
        } finally {
            host.clear()
        }
    }

    @Test fun firstAttachToEmptyContainerSkipsEntryAnimation() {
        val (host, container) = newHost(capacity = 4)
        try {
            host.show(container, "about", R.layout.tab_general_about) {}
            val shown = container.getChildAt(0)
            assertEquals(1f, shown.alpha, 0f)
            assertEquals(0f, shown.translationX, 0f)
        } finally {
            host.clear()
        }
    }

    @Test fun showSectionReusesShellSelectsBeforeAttachAndClearsOnClear() {
        val (host, container) = newHost(capacity = 2)
        val events = mutableListOf<String>()
        var inflates = 0
        try {
            val first = host.showSection(
                container = container,
                key = "sec",
                inflate = { _, _ -> inflates++; FrameLayout(container.context) },
                rootOf = { it },
                bindOnce = { events += "bind" },
                select = { view -> events += "select:${view.parent === container}" }
            )
            assertSame(first, host.cachedSection("sec"))
            assertEquals(listOf("bind", "select:false"), events)
            assertEquals(1, inflates)

            val second = host.showSection(
                container = container,
                key = "sec",
                inflate = { _, _ -> inflates++; FrameLayout(container.context) },
                rootOf = { it },
                select = { events += "reselect" }
            )
            assertSame(first, second)
            assertEquals(1, inflates)
            host.clear()
            assertEquals(null, host.cachedSection("sec"))
        } finally {
            host.clear()
        }
    }
}
