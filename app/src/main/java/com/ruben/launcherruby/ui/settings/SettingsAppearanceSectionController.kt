package com.ruben.launcherruby.ui.settings

import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.SectionAppearanceBinding
import com.ruben.launcherruby.databinding.TabAppearanceBackgroundsBinding
import com.ruben.launcherruby.databinding.TabAppearanceDisplayBinding
import com.ruben.launcherruby.databinding.TabAppearanceEffectsBinding
import com.ruben.launcherruby.databinding.TabAppearanceThemeBinding
import com.ruben.launcherruby.databinding.TabDisplayBrightnessBinding
import com.ruben.launcherruby.databinding.TabDisplayDarkmodeBinding
import com.ruben.launcherruby.databinding.TabDisplayLedBinding
import com.ruben.launcherruby.databinding.TabDisplayNocheBinding
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.databinding.TabFeaturesSplashBinding
import com.ruben.launcherruby.databinding.TabFeaturesWallpaperBinding

internal class SettingsAppearanceSectionController(
    private val activity: AppCompatActivity,
    private val rootContainer: FrameLayout,
    private val tabHost: SettingsTabHostController,
    private val themeController: SettingsThemeController,
    private val displayController: SettingsDisplayController,
    private val styler: SettingsUiStyler,
    private val updateTab: (TextView, Boolean) -> Unit,
    private val onTabChanged: (String) -> Unit
) {
    private enum class DarkModeContent { THEME, EFFECTS, SCREEN }

    private var activeTab = "home"
    private var backgroundSubtab = "wallpaper"
    private var displaySubtab = "brightness"
    private var themeSubtab = "visual"
    private var effectsSubtab = "motion"

    fun show(initialTab: String, nestedTab: String? = null) {
        restoreNestedTab(initialTab, nestedTab)
        rootContainer.removeAllViews()
        val section = SectionAppearanceBinding.inflate(
            activity.layoutInflater,
            rootContainer,
            false
        )
        val tabs = mapOf(
            "home" to section.tabAppearanceHome,
            "theme" to section.tabAppearanceTheme,
            "display" to section.tabAppearanceDisplay,
            "backgrounds" to section.tabAppearanceBackgrounds,
            "effects" to section.tabAppearanceEffects,
            "lighting" to section.tabAppearanceLighting
        )

        fun select(key: String) {
            val resolved = key.takeIf { it in tabs } ?: "home"
            activeTab = resolved
            onTabChanged(resolved)
            tabs.forEach { (tabKey, view) -> updateTab(view, tabKey == resolved) }
            when (resolved) {
                "theme" -> showTheme(section.appearanceContent)
                "display" -> showDisplay(section.appearanceContent)
                "backgrounds" -> showBackgrounds(section.appearanceContent)
                "effects" -> showEffects(section.appearanceContent)
                "lighting" -> showLed(section.appearanceContent)
                else -> showDashboard(section.appearanceContent)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { select(key) } }
        select(initialTab)
        rootContainer.addView(section.root)
        styler.applyLightThemeContrast(section.root)
    }

    fun onWallpaperSaved() {
        backgroundSubtab = "wallpaper"
        tabHost.invalidate("theme_wall")
        tabHost.invalidate("appearance_backgrounds")
        show("backgrounds")
    }

    fun onSplashSaved() {
        backgroundSubtab = "splash"
        tabHost.invalidate("theme_spl")
        tabHost.invalidate("appearance_backgrounds")
        show("backgrounds")
    }

    fun currentNestedTab(): String? = when (activeTab) {
        "backgrounds" -> backgroundSubtab
        "display" -> displaySubtab
        "theme" -> themeSubtab
        "effects" -> effectsSubtab
        else -> null
    }

    private fun showDashboard(
        container: FrameLayout,
        cacheKey: String = "theme_dash",
        themeOnly: Boolean = false,
        effectsOnly: Boolean = false
    ) {
        tabHost.show(container, cacheKey, R.layout.tab_features_dashboard) { view ->
            val tab = TabFeaturesDashboardBinding.bind(view)
            themeController.bindDashboard(tab)
            applyDashboardVisibility(tab, themeOnly, effectsOnly)
        }
    }

    private fun applyDashboardVisibility(
        tab: TabFeaturesDashboardBinding,
        themeOnly: Boolean,
        effectsOnly: Boolean
    ) {
        val children = tab.dashboardSettingsContent.children.toList()
        val themeStart = children.indexOf(tab.txtThemeVisualTitle)
        val themeEnd = children.indexOf(tab.rowGlobalDynamic)
        val effectsStart = children.indexOf(tab.txtVisualEffectsTitle)
        if (themeStart < 0 || themeEnd < themeStart || effectsStart <= themeEnd) return

        children.forEachIndexed { index, child ->
            val isTheme = index in themeStart..themeEnd
            val isEffects = index >= effectsStart
            val isOther = index > themeEnd && index < effectsStart
            child.visibility = if (
                if (themeOnly) isTheme else if (effectsOnly) isEffects else isOther
            ) View.VISIBLE else View.GONE
        }
    }

    private fun showWallpaper(container: FrameLayout) {
        tabHost.show(container, "theme_wall", R.layout.tab_features_wallpaper) { view ->
            themeController.bindWallpaper(TabFeaturesWallpaperBinding.bind(view))
        }
    }

    private fun showSplash(container: FrameLayout) {
        tabHost.show(container, "theme_spl", R.layout.tab_features_splash) { view ->
            themeController.bindSplash(TabFeaturesSplashBinding.bind(view))
        }
    }

    private fun showBackgrounds(container: FrameLayout) {
        tabHost.show(container, "appearance_backgrounds", R.layout.tab_appearance_backgrounds) { view ->
            val group = TabAppearanceBackgroundsBinding.bind(view)
            fun select(wallpaper: Boolean) {
                backgroundSubtab = if (wallpaper) "wallpaper" else "splash"
                updateTab(group.tabWallpaper, wallpaper)
                updateTab(group.tabSplash, !wallpaper)
                if (wallpaper) showWallpaper(group.backgroundsContent) else showSplash(group.backgroundsContent)
                onTabChanged("backgrounds")
            }
            group.tabWallpaper.setOnClickListener { select(true) }
            group.tabSplash.setOnClickListener { select(false) }
            select(backgroundSubtab != "splash")
        }
    }

    private fun showDisplay(container: FrameLayout) {
        tabHost.show(container, "appearance_display", R.layout.tab_appearance_display) { view ->
            val group = TabAppearanceDisplayBinding.bind(view)
            fun select(page: String) {
                displaySubtab = page
                updateTab(group.tabBrightness, page == "brightness")
                updateTab(group.tabNight, page == "night")
                updateTab(group.tabScreen, page == "screen")
                when (page) {
                    "night" -> showNight(group.displayContent)
                    "screen" -> showDarkMode(group.displayContent, "appearance_display_screen", DarkModeContent.SCREEN)
                    else -> showBrightness(group.displayContent)
                }
                onTabChanged("display")
            }
            group.tabBrightness.setOnClickListener { select("brightness") }
            group.tabNight.setOnClickListener { select("night") }
            group.tabScreen.setOnClickListener { select("screen") }
            select(displaySubtab)
        }
    }

    private fun showTheme(container: FrameLayout) {
        tabHost.show(container, "appearance_theme", R.layout.tab_appearance_theme) { view ->
            val group = TabAppearanceThemeBinding.bind(view)
            fun select(visualTheme: Boolean) {
                themeSubtab = if (visualTheme) "visual" else "mode"
                updateTab(group.tabVisualTheme, visualTheme)
                updateTab(group.tabLightDarkMode, !visualTheme)
                if (visualTheme) {
                    showDashboard(group.themeContent, "appearance_theme_choices", themeOnly = true)
                } else {
                    showDarkMode(group.themeContent, "appearance_theme_mode", DarkModeContent.THEME)
                }
                onTabChanged("theme")
            }
            group.tabVisualTheme.setOnClickListener { select(true) }
            group.tabLightDarkMode.setOnClickListener { select(false) }
            select(themeSubtab != "mode")
        }
    }

    private fun showEffects(container: FrameLayout) {
        tabHost.show(container, "appearance_effects", R.layout.tab_appearance_effects) { view ->
            val group = TabAppearanceEffectsBinding.bind(view)
            fun select(motion: Boolean) {
                effectsSubtab = if (motion) "motion" else "dashboard"
                updateTab(group.tabMotion, motion)
                updateTab(group.tabDashboardEffects, !motion)
                if (motion) {
                    showDarkMode(group.effectsContent, "appearance_effects_motion", DarkModeContent.EFFECTS)
                } else {
                    showDashboard(group.effectsContent, "appearance_effects_dashboard", effectsOnly = true)
                }
                onTabChanged("effects")
            }
            group.tabMotion.setOnClickListener { select(true) }
            group.tabDashboardEffects.setOnClickListener { select(false) }
            select(effectsSubtab != "dashboard")
        }
    }

    private fun showDarkMode(container: FrameLayout, cacheKey: String, content: DarkModeContent) {
        tabHost.show(container, cacheKey, R.layout.tab_display_darkmode) { view ->
            val tab = TabDisplayDarkmodeBinding.bind(view)
            displayController.bindDarkMode(tab)
            tab.txtAppearanceSectionTitle.text = when (content) {
                DarkModeContent.THEME -> "Modo claro y oscuro"
                DarkModeContent.EFFECTS -> "Efectos y movimiento"
                DarkModeContent.SCREEN -> "Pantalla encendida"
            }
            tab.rowAppearanceMode.visibility = if (content == DarkModeContent.THEME) View.VISIBLE else View.GONE
            tab.rowKeepScreenOn.visibility = if (content == DarkModeContent.SCREEN) View.VISIBLE else View.GONE
            val effectsVisibility = if (content == DarkModeContent.EFFECTS) View.VISIBLE else View.GONE
            tab.rowMotionPresets.visibility = effectsVisibility
            tab.layoutMotionCustom.visibility = effectsVisibility
            tab.rowReduceMotionDriving.visibility = effectsVisibility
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
            "backgrounds" -> nestedTab?.let { backgroundSubtab = it }
            "display" -> nestedTab?.let { displaySubtab = it }
            "theme" -> nestedTab?.let { themeSubtab = it }
            "effects" -> nestedTab?.let { effectsSubtab = it }
        }
    }
}
