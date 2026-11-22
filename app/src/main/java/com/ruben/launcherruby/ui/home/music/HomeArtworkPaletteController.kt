package com.ruben.launcherruby.ui.home.music

import android.view.View
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.home.HomeViews

/** Applies palette presentation; artwork acceptance and asynchronous freshness stay with the caller. */
internal class HomeArtworkPaletteController(
    private val views: HomeViews,
    private val animatedBackgroundMode: () -> Int,
    private val globalDynamicBackground: () -> Boolean,
    private val wallpaperActive: () -> Boolean,
    private val isActivityDestroyed: () -> Boolean,
    private val onApplyTheme: () -> Unit,
    private val onApplyCanvasMode: () -> Unit,
    private val onApplyProgressColor: (Int) -> Unit,
    private val onSyncLeds: (Int?) -> Unit,
    private val accentColor: () -> Int,
    private val onArtworkThemeColorsChanged: (Int?, Int?) -> Unit,
    private val decorativeEffectsAllowed: () -> Boolean,
    private val reapplyBackdrop: () -> Unit,
    private val backgroundStyle: () -> String = { MusicBackgroundStylePolicy.GRADIENT },
    private val onRestoreGlobalBackground: () -> Unit = onApplyTheme
) {
    var dynamicMusicPaletteApplied = false
        private set
    private var hasReportedArtworkDominantColor = false
    private var reportedArtworkDominantColor: Int? = null
    private var reportedArtworkVibrantColor: Int? = null

    fun resetDynamicPalette() {
        dynamicMusicPaletteApplied = false
    }

    fun apply(result: HomePaletteExtractor.Result, acceptedRealArtwork: Boolean) {
        if (isActivityDestroyed()) return
        val mode = animatedBackgroundMode()

        val globalAnimatedBackground = views.animatedBackground
            ?.takeIf { it !== views.musicAnimatedBackground }
        val musicAnimatedBackground = views.musicAnimatedBackground
        val isStaticPalette = MusicBackgroundStylePolicy.isStaticPaletteEnabled(mode, backgroundStyle())
        views.musicAnimatedBackground?.setStaticPresentation(isStaticPalette)
        val usesArtworkBackdrop = MusicBackgroundStylePolicy.isArtworkEnabled(
            animatedMode = mode,
            style = backgroundStyle(),
            hasBackdropView = views.musicAlbumBackdrop != null
        )
        val gradientVisibility = if (mode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        globalAnimatedBackground?.visibility = gradientVisibility
        if (!usesArtworkBackdrop) musicAnimatedBackground?.visibility = gradientVisibility

        if (mode == Prefs.BG_MODE_MUSIC) {
            dynamicMusicPaletteApplied = true
            val isGlobalDynamic = globalDynamicBackground()
            if (isGlobalDynamic) {
                reportArtworkThemeColors(
                    dominantColor = result.dominantColor.takeIf { acceptedRealArtwork },
                    vibrantColor = result.vibrantSwatchColor.takeIf { acceptedRealArtwork }
                )
                globalAnimatedBackground?.setColores(result.vibrant, result.dimmed)
                if (!wallpaperActive()) {
                    views.backgroundGradient?.setColorFilter(result.dimmed, android.graphics.PorterDuff.Mode.MULTIPLY)
                }
            } else {
                clearArtworkThemeColors()
                onRestoreGlobalBackground()
                if (!wallpaperActive()) {
                    views.backgroundGradient?.clearColorFilter()
                }
            }
            onApplyCanvasMode()
            onApplyProgressColor(result.vibrant)
            views.radioWaveView?.setColor(result.vibrant)
            if (decorativeEffectsAllowed()) onSyncLeds(result.led)
            musicAnimatedBackground?.setColores(result.vibrant, result.dimmed)
        } else {
            dynamicMusicPaletteApplied = false
            clearArtworkThemeColors()
            onApplyTheme()
            val themeColor = accentColor()
            onApplyProgressColor(themeColor)
            views.radioWaveView?.setColor(themeColor)
            if (decorativeEffectsAllowed()) onSyncLeds(themeColor)
        }
        reapplyBackdrop()
    }

    private fun reportArtworkThemeColors(dominantColor: Int?, vibrantColor: Int?) {
        if (hasReportedArtworkDominantColor &&
            reportedArtworkDominantColor == dominantColor &&
            reportedArtworkVibrantColor == vibrantColor
        ) return
        hasReportedArtworkDominantColor = true
        reportedArtworkDominantColor = dominantColor
        reportedArtworkVibrantColor = vibrantColor
        onArtworkThemeColorsChanged(dominantColor, vibrantColor)
    }

    fun clearArtworkThemeColors() {
        val shouldNotify = hasReportedArtworkDominantColor &&
            (reportedArtworkDominantColor != null || reportedArtworkVibrantColor != null)
        hasReportedArtworkDominantColor = false
        reportedArtworkDominantColor = null
        reportedArtworkVibrantColor = null
        if (shouldNotify) onArtworkThemeColorsChanged(null, null)
    }
}
