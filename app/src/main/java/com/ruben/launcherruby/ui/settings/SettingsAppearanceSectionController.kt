package com.ruben.launcherruby.ui.settings

import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.SectionAppearanceBinding
import com.ruben.launcherruby.databinding.TabAppearanceDisplayBinding
import com.ruben.launcherruby.databinding.TabAppearanceEffectsBinding
import com.ruben.launcherruby.databinding.TabAppearanceThemeBinding
import com.ruben.launcherruby.databinding.TabDisplayBrightnessBinding
import com.ruben.launcherruby.databinding.TabDisplayDarkmodeBinding
import com.ruben.launcherruby.databinding.TabDisplayScreenBinding
import com.ruben.launcherruby.databinding.TabAppearanceMotionBinding
import com.ruben.launcherruby.databinding.TabDisplayLedBinding
import com.ruben.launcherruby.databinding.TabDisplayNocheBinding
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.databinding.TabAppearanceThemeChoicesBinding
import com.ruben.launcherruby.databinding.TabAppearanceDashboardEffectsBinding
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import androidx.activity.result.ActivityResultLauncher
import com.ruben.launcherruby.databinding.TabFeaturesWallpaperBinding

internal class SettingsAppearanceSectionController(
    private val activity: AppCompatActivity,
    private val rootContainer: FrameLayout,
    private val tabHost: SettingsTabHostController,
    private val themeController: SettingsThemeController,
    private val imageController: SettingsImageController,
    private val pickWallpaper: ActivityResultLauncher<Array<String>>,
    private val displayController: SettingsDisplayController,
    private val musicController: SettingsMusicController,
    private val styler: SettingsUiStyler,
    private val updateTab: (TextView, Boolean) -> Unit,
    private val onTabChanged: (String) -> Unit
) {
    private var activeTab = "home"
    private var displaySubtab = "brightness"
    private var themeSubtab = "visual"
    private var effectsSubtab = "motion"

    fun show(initialTab: String, nestedTab: String? = null) {
        restoreNestedTab(initialTab, nestedTab)
        fun tabsOf(section: SectionAppearanceBinding) = mapOf(
            "home" to section.tabAppearanceHome,
            "theme" to section.tabAppearanceTheme,
            "display" to section.tabAppearanceDisplay,
            "backgrounds" to section.tabAppearanceBackgrounds,
            "music" to section.tabAppearanceMusic,
            "effects" to section.tabAppearanceEffects,
            "lighting" to section.tabAppearanceLighting
        )

        fun select(section: SectionAppearanceBinding, key: String) {
            val tabs = tabsOf(section)
            val resolved = key.takeIf { it in tabs } ?: "home"
            activeTab = resolved
            onTabChanged(resolved)
            tabs.forEach { (tabKey, view) -> updateTab(view, tabKey == resolved) }
            when (resolved) {
                "theme" -> showTheme(section.appearanceContent)
                "display" -> showDisplay(section.appearanceContent)
                "backgrounds" -> showBackgrounds(section.appearanceContent)
                "music" -> showMusic(section.appearanceContent)
                "effects" -> showEffects(section.appearanceContent)
                "lighting" -> showLed(section.appearanceContent)
                else -> showDashboard(section.appearanceContent)
            }
        }

        tabHost.showSection(
            container = rootContainer,
            key = "appearance",
            inflate = { inflater, parent -> SectionAppearanceBinding.inflate(inflater, parent, false) },
            rootOf = { it.root },
            bindOnce = { section ->
                tabsOf(section).forEach { (key, view) -> view.setOnClickListener { select(section, key) } }
            },
            select = { section -> select(section, initialTab) }
        )
    }

    fun onWallpaperSaved() {
        tabHost.invalidate("theme_wall")
        val current = tabHost.cachedSection("appearance") as? SectionAppearanceBinding
        if (current != null && current.root.parent === rootContainer && activeTab == "backgrounds") {
            showWallpaper(current.appearanceContent)
        }
    }

    fun currentNestedTab(): String? = when (activeTab) {
        "display" -> displaySubtab
        "theme" -> themeSubtab
        "effects" -> effectsSubtab
        else -> null
    }

    private fun showDashboard(container: FrameLayout) {
        tabHost.show(container, "theme_dash", R.layout.tab_features_dashboard) { view ->
            themeController.bindDashboard(TabFeaturesDashboardBinding.bind(view))
        }
    }

    private fun showThemeChoices(container: FrameLayout) {
        tabHost.show(
            container = container,
            cacheKey = "appearance_theme_choices",
            layoutRes = R.layout.tab_appearance_theme_choices,
            onShow = { view ->
                themeController.refreshThemeChoices(TabAppearanceThemeChoicesBinding.bind(view))
                null
            }
        ) { view ->
            themeController.bindThemeChoices(TabAppearanceThemeChoicesBinding.bind(view))
        }
    }

    private fun showDashboardEffects(container: FrameLayout) {
        tabHost.show(
            container = container,
            cacheKey = "appearance_effects_dashboard",
            layoutRes = R.layout.tab_appearance_dashboard_effects,
            onShow = { view ->
                themeController.refreshDashboardEffectsVisibility(TabAppearanceDashboardEffectsBinding.bind(view))
                null
            }
        ) { view ->
            themeController.bindDashboardEffects(TabAppearanceDashboardEffectsBinding.bind(view))
        }
    }

    private fun showWallpaper(container: FrameLayout) {
        tabHost.show(container, "theme_wall", R.layout.tab_features_wallpaper) { view ->
            imageController.bindWallpaper(TabFeaturesWallpaperBinding.bind(view), styler, pickWallpaper)
        }
    }

    private fun showBackgrounds(container: FrameLayout) {
        showWallpaper(container)
    }

    private fun showMusic(container: FrameLayout) {
        tabHost.show(
            container,
            "appearance_music_visual",
            R.layout.tab_features_music,
            onShow = { view ->
                musicController.onShowVisual(TabFeaturesMusicBinding.bind(view))
                null
            },
            init = { view -> musicController.bindVisual(TabFeaturesMusicBinding.bind(view)) }
        )
    }

    private fun showDisplay(container: FrameLayout) {
        fun bind(view: View) {
            val group = TabAppearanceDisplayBinding.bind(view)
            fun select(page: String) {
                displaySubtab = page
                updateTab(group.tabBrightness, page == "brightness")
                updateTab(group.tabNight, page == "night")
                updateTab(group.tabScreen, page == "screen")
                when (page) {
                    "night" -> showNight(group.displayContent)
                    "screen" -> showScreenOn(group.displayContent)
                    else -> showBrightness(group.displayContent)
                }
                onTabChanged("display")
            }
            group.tabBrightness.setOnClickListener { select("brightness") }
            group.tabNight.setOnClickListener { select("night") }
            group.tabScreen.setOnClickListener { select("screen") }
            select(displaySubtab)
        }
        tabHost.show(
            container, "appearance_display", R.layout.tab_appearance_display,
            onShow = { bind(it); null }, init = {}
        )
    }

    private fun showTheme(container: FrameLayout) {
        fun bind(view: View) {
            val group = TabAppearanceThemeBinding.bind(view)
            fun select(visualTheme: Boolean) {
                themeSubtab = if (visualTheme) "visual" else "mode"
                updateTab(group.tabVisualTheme, visualTheme)
                updateTab(group.tabLightDarkMode, !visualTheme)
                if (visualTheme) {
                    showThemeChoices(group.themeContent)
                } else {
                    showDarkMode(group.themeContent)
                }
                onTabChanged("theme")
            }
            group.tabVisualTheme.setOnClickListener { select(true) }
            group.tabLightDarkMode.setOnClickListener { select(false) }
            select(themeSubtab != "mode")
        }
        tabHost.show(
            container, "appearance_theme", R.layout.tab_appearance_theme,
            onShow = { bind(it); null }, init = {}
        )
    }

    private fun showEffects(container: FrameLayout) {
        fun bind(view: View) {
            val group = TabAppearanceEffectsBinding.bind(view)
            fun select(motion: Boolean) {
                effectsSubtab = if (motion) "motion" else "dashboard"
                updateTab(group.tabMotion, motion)
                updateTab(group.tabDashboardEffects, !motion)
                if (motion) {
                    showMotion(group.effectsContent)
                } else {
                    showDashboardEffects(group.effectsContent)
                }
                onTabChanged("effects")
            }
            group.tabMotion.setOnClickListener { select(true) }
            group.tabDashboardEffects.setOnClickListener { select(false) }
            select(effectsSubtab != "dashboard")
        }
        tabHost.show(
            container, "appearance_effects", R.layout.tab_appearance_effects,
            onShow = { bind(it); null }, init = {}
        )
    }

    private fun showDarkMode(container: FrameLayout) {
        tabHost.show(container, "appearance_theme_mode", R.layout.tab_display_darkmode,
            onShow = { view -> themeController.bindDarkMode(TabDisplayDarkmodeBinding.bind(view)); null }, init = {})
    }

    private fun showScreenOn(container: FrameLayout) {
        tabHost.show(container, "appearance_display_screen", R.layout.tab_display_screen) { view ->
            displayController.bindScreenOn(TabDisplayScreenBinding.bind(view))
        }
    }

    private fun showMotion(container: FrameLayout) {
        tabHost.show(container, "appearance_effects_motion", R.layout.tab_appearance_motion) { view ->
            displayController.bindMotion(TabAppearanceMotionBinding.bind(view))
        }
    }

    private fun showBrightness(container: FrameLayout) {
        tabHost.show(container, "disp_bright", R.layout.tab_display_brightness) { view ->
            displayController.bindBrightness(TabDisplayBrightnessBinding.bind(view))
        }
    }

    private fun showNight(container: FrameLayout) {
        tabHost.show(container, "disp_noche", R.layout.tab_display_noche) { view ->
            displayController.bindNoche(TabDisplayNocheBinding.bind(view))
        }
    }

    private fun showLed(container: FrameLayout) {
        tabHost.show(container, "disp_led", R.layout.tab_display_led) { view ->
            displayController.bindLed(TabDisplayLedBinding.bind(view))
        }
    }

    private fun restoreNestedTab(tab: String, nestedTab: String?) {
        when (tab) {
            "display" -> nestedTab?.let { displaySubtab = it }
            "theme" -> nestedTab?.let { themeSubtab = it }
            "effects" -> nestedTab?.let { effectsSubtab = it }
        }
    }
}
