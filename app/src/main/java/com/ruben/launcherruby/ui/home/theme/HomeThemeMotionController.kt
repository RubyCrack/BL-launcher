package com.ruben.launcherruby.ui.home.theme

import android.view.View
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.music.MusicBackgroundStylePolicy
import com.ruben.launcherruby.ui.home.music.MusicPanelContrastPolicy
import com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardController
import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import kotlinx.coroutines.CoroutineScope

internal interface HomeThemeMotionPort {
    fun renderTheme(
        theme: String,
        reason: HomeThemeApplyReason,
        animatedBackgroundEnabled: Boolean,
        onlyIfChanged: Boolean
    ): Boolean
    fun clearDynamicPalette()
    fun restoreGlobalBackground(theme: String) = Unit
    fun onDestroy() = Unit
    fun reevaluateBackdropTransition()
    fun applyCanvas(intensity: String, active: Boolean)
    fun resumeAnimatedBackground()
    fun pauseAnimatedBackground()
    fun notifyPhoneMotionPolicy()
    fun manageRadioWave()
    fun hideRadioWave()
    fun setMapDecorativeMotion(enabled: Boolean)
}

internal class HomeThemeMotionController(
    private val port: HomeThemeMotionPort,
    private val environment: () -> Environment,
    private val animatedBackgroundEnabled: () -> Boolean = {
        environment().animatedBackgroundEnabled
    },
    private val isHostAlive: () -> Boolean = { true }
) {
    private var resumed = false
    private var destroyed = false
    private var lastAppliedSnapshot: Environment? = null

    data class Environment(
        val animatedBackgroundEnabled: Boolean,
        val canvasIntensity: String,
        val musicCanvasActive: Boolean,
        val startupMotionAllowed: Boolean,
        val ambientMotionEnabled: Boolean,
        val musicPlaying: Boolean,
        val mapMotionEnabled: Boolean,
        val thermalHot: Boolean,
        val suppressedBySpeed: Boolean,
        val reverseActive: Boolean,
        val powerAwake: Boolean = true
    )

    fun applyTheme(
        theme: String,
        applyMotion: Boolean = true,
        reason: HomeThemeApplyReason = HomeThemeApplyReason.REGULAR,
        onlyIfChanged: Boolean = false
    ) {
        if (destroyed) return
        val changed = port.renderTheme(theme, reason, animatedBackgroundEnabled(), onlyIfChanged)
        if (!applyMotion) {
            lastAppliedSnapshot = null
            port.pauseAnimatedBackground()
            return
        }
        if (changed) port.clearDynamicPalette()
        val snapshot = environment()
        if (!changed && snapshot == lastAppliedSnapshot) return
        if (!snapshot.startupMotionAllowed) applyCanvasMode(snapshot)
        applyMotionPreference(snapshot)
    }

    fun applyMotionPreference() {
        if (destroyed) return
        applyMotionPreference(environment())
    }

    fun restoreGlobalBackground(theme: String) {
        if (destroyed) return
        port.restoreGlobalBackground(theme)
    }

    /** Replays only the policy of a newly attached, deferred map. */
    fun applyMapMotionPreference() {
        if (destroyed) return
        applyMapMotionPreference(environment())
    }

    fun applyCanvasMode() {
        if (destroyed) return
        applyCanvasMode(environment())
    }

    fun updateAnimatedBackground() {
        if (destroyed) return
        updateAnimatedBackground(environment())
    }

    fun onResume() {
        if (destroyed) return
        resumed = true
        updateAnimatedBackground()
    }

    fun onPause() {
        if (destroyed) return
        resumed = false
        port.pauseAnimatedBackground()
    }

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        resumed = false
        lastAppliedSnapshot = null
        port.pauseAnimatedBackground()
        port.onDestroy()
    }

    private fun applyMotionPreference(snapshot: Environment) {
        lastAppliedSnapshot = snapshot
        port.reevaluateBackdropTransition()
        if (!snapshot.startupMotionAllowed) {
            port.notifyPhoneMotionPolicy()
            port.pauseAnimatedBackground()
            port.hideRadioWave()
            port.setMapDecorativeMotion(false)
            return
        }

        val decorativeMotionAllowed = snapshot.decorativeMotionAllowed()
        applyCanvasMode(snapshot)
        updateAnimatedBackground(snapshot)
        port.notifyPhoneMotionPolicy()
        if (decorativeMotionAllowed) {
            port.manageRadioWave()
        } else {
            port.hideRadioWave()
        }
        applyMapMotionPreference(snapshot)
    }

    private fun applyMapMotionPreference(snapshot: Environment) {
        port.setMapDecorativeMotion(isHostAlive() && snapshot.startupMotionAllowed &&
            snapshot.mapMotionEnabled && snapshot.decorativeMotionAllowed())
    }

    private fun applyCanvasMode(snapshot: Environment) {
        port.applyCanvas(snapshot.canvasIntensity, snapshot.musicCanvasActive)
    }

    private fun updateAnimatedBackground(snapshot: Environment) {
        val shouldAnimate = resumed &&
            isHostAlive() &&
            snapshot.animatedBackgroundEnabled &&
            snapshot.startupMotionAllowed &&
            snapshot.ambientMotionEnabled &&
            snapshot.musicPlaying &&
            snapshot.decorativeMotionAllowed()
        if (shouldAnimate) {
            port.resumeAnimatedBackground()
        } else {
            port.pauseAnimatedBackground()
        }
    }

    private fun Environment.decorativeMotionAllowed(): Boolean =
        powerAwake && !thermalHot && !suppressedBySpeed && !reverseActive
}

internal class AndroidHomeThemeMotionPort(
    private val scope: CoroutineScope,
    private val views: HomeViews,
    private val profilePrefs: ProfilePrefsManager,
    private val accentViews: () -> List<View>,
    private val classicDashboard: () -> HomeClassicDashboardController?,
    private val applyProgressColor: (Int) -> Unit,
    private val notifyMapThemeChanged: () -> Unit,
    private val isHostAlive: () -> Boolean,
    private val clearDynamicPaletteAction: () -> Unit,
    private val reevaluateBackdropAction: () -> Unit,
    private val phoneMotionAction: () -> Unit,
    private val manageRadioWaveAction: () -> Unit,
    private val hideRadioWaveAction: () -> Unit,
    private val mapDecorativeMotionAction: (Boolean) -> Unit,
    private val reapplyMusicPaletteAction: () -> Unit = {},
    private val refreshMusicIconTheme: (String) -> Unit = {}
) : HomeThemeMotionPort {
    private data class ThemePresentation(
        val theme: String,
        val profile: String,
        val animatedBackgroundEnabled: Boolean,
        val animatedMode: Int,
        val backgroundStyle: String,
        val globalDynamicBackground: Boolean,
        val wallpaperKey: String?,
        val coldShell: Boolean,
        val accentViews: List<View>
    )

    private var lastPresentation: ThemePresentation? = null

    override fun renderTheme(
        theme: String,
        reason: HomeThemeApplyReason,
        animatedBackgroundEnabled: Boolean,
        onlyIfChanged: Boolean
    ): Boolean {
        val coldShell = reason == HomeThemeApplyReason.COLD_SHELL
        val presentation = ThemePresentation(
            theme, profilePrefs.activeProfile, animatedBackgroundEnabled,
            profilePrefs.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE),
            MusicBackgroundStylePolicy.normalize(
                profilePrefs.getString(Prefs.Key.MUSIC_BACKGROUND_STYLE, Prefs.Default.MUSIC_BACKGROUND_STYLE)
            ),
            profilePrefs.getBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, Prefs.Default.GLOBAL_DYNAMIC_BACKGROUND),
            LauncherBackgrounds.wallpaperKey(profilePrefs), coldShell, accentViews()
        )
        if (!coldShell) {
            LauncherBackgrounds.renderWallpaper(
                scope,
                views.backgroundGradient,
                profilePrefs,
                onFallbackRendered = reapplyMusicPaletteAction,
                alive = isHostAlive
            )
        }
        if (onlyIfChanged && presentation == lastPresentation) return false
        val wallpaperVisible = if (coldShell) {
            LauncherBackgrounds.renderCachedWallpaper(views.backgroundGradient, profilePrefs)
        } else {
            LauncherBackgrounds.isWallpaperActive(profilePrefs)
        }

        views.musicAnimatedBackground?.setStaticPresentation(MusicBackgroundStylePolicy.isStaticPaletteEnabled(
            presentation.animatedMode,
            presentation.backgroundStyle
        ))
        views.musicAnimatedBackground?.setMaxColorChannel(MusicPanelContrastPolicy.MAX_SURFACE_CHANNEL)
        views.animatedBackground
            ?.takeIf { it !== views.musicAnimatedBackground }
            ?.setStaticPresentation(true)
        ThemeManager.applyTheme(
            theme,
            views.animatedBackground,
            if (wallpaperVisible) null else views.backgroundGradient,
            presentation.accentViews
        )
        views.musicAnimatedBackground
            ?.takeIf { it !== views.animatedBackground }
            ?.let { ThemeManager.applyTheme(theme, it) }
        views.phoneAnimatedBackground?.let {
            it.setMaxColorChannel(MusicPanelContrastPolicy.MAX_SURFACE_CHANNEL)
            ThemeManager.applyTheme(theme, it)
        }
        val colors = ThemeManager.getThemeColors(theme)
        classicDashboard()?.let { dashboard ->
            dashboard.applyThemeColors(colors.primary, colors.secondary, colors.accent)
        }
        applyProgressColor(colors.accent)
        refreshMusicIconTheme(theme)
        views.animatedBackground?.takeIf { it !== views.musicAnimatedBackground }?.visibility =
            if (animatedBackgroundEnabled || views.backgroundGradient == null) View.VISIBLE else View.GONE
        if (coldShell) {
            views.musicAnimatedBackground?.visibility = if (animatedBackgroundEnabled) View.VISIBLE else View.GONE
        }
        notifyMapThemeChanged()
        lastPresentation = presentation
        return true
    }

    override fun clearDynamicPalette() = clearDynamicPaletteAction()
    override fun restoreGlobalBackground(theme: String) {
        val wallpaperVisible = LauncherBackgrounds.isWallpaperActive(profilePrefs)
        val globalAnimated = views.animatedBackground?.takeIf { it !== views.musicAnimatedBackground }
        ThemeManager.applyTheme(
            theme,
            globalAnimated,
            if (wallpaperVisible) null else views.backgroundGradient,
            emptyList()
        )
    }
    override fun onDestroy() {
        lastPresentation = null
    }
    override fun reevaluateBackdropTransition() = reevaluateBackdropAction()
    override fun applyCanvas(intensity: String, active: Boolean) {
        forEachDashboardGradient { it.configureCanvas(enabled = active, intensity = intensity) }
    }
    override fun resumeAnimatedBackground() {
        forEachDashboardGradient(AnimatedGradientView::reanudarAnimador)
    }
    override fun pauseAnimatedBackground() {
        forEachDashboardGradient(AnimatedGradientView::pausarAnimador)
    }

    private inline fun forEachDashboardGradient(action: (AnimatedGradientView) -> Unit) {
        views.animatedBackground?.let(action)
        views.musicAnimatedBackground
            ?.takeIf { it !== views.animatedBackground }
            ?.let(action)
    }
    override fun notifyPhoneMotionPolicy() = phoneMotionAction()
    override fun manageRadioWave() = manageRadioWaveAction()
    override fun hideRadioWave() = hideRadioWaveAction()
    override fun setMapDecorativeMotion(enabled: Boolean) = mapDecorativeMotionAction(enabled)
}
