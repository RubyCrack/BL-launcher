package com.ruben.launcherruby.ui.home.music

import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.AutoResizeTextView

interface HomeNativeRadioPresentationViewPort {
    fun cacheDefaults()
    fun render(active: Boolean, isCard: Boolean)
}

class HomeNativeRadioPresentationController(
    private val views: HomeNativeRadioPresentationViewPort,
    private val isCard: () -> Boolean
) {
    constructor(
        views: HomeViews,
        density: Float,
        isCard: () -> Boolean
    ) : this(
        AndroidHomeNativeRadioPresentationViewPort(views, density),
        isCard
    )

    var isActive: Boolean = false
        private set

    fun cacheDefaults() {
        views.cacheDefaults()
    }

    fun render(state: MusicManager.MusicState) {
        val active = state.esRadioNativaSinCaratula
        if (active == isActive) return

        isActive = active
        views.render(active, isCard())
    }
}

private class AndroidHomeNativeRadioPresentationViewPort(
    private val views: HomeViews,
    private val density: Float
) : HomeNativeRadioPresentationViewPort {
    private var radioWaveDefaultHeight = 0
    private var songTextNormalSizePx = 0f
    private var artistTextNormalSizePx = 0f
    private var songTextNormalTypeface: Typeface? = null

    override fun cacheDefaults() {
        val waveHeight = views.radioWaveView?.layoutParams?.height ?: 0
        if (radioWaveDefaultHeight <= 0 && waveHeight > 0) radioWaveDefaultHeight = waveHeight
        if (songTextNormalSizePx <= 0f) {
            views.txtSongName?.let { view ->
                songTextNormalSizePx = view.textSize
                songTextNormalTypeface = view.typeface
            }
        }
        if (artistTextNormalSizePx <= 0f) {
            views.txtArtistAndAlbum?.let { artistTextNormalSizePx = it.textSize }
        }
    }

    override fun render(active: Boolean, isCard: Boolean) {
        views.albumCard?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }
        views.imgAlbum?.apply { animate().cancel(); visibility = View.VISIBLE; alpha = 1f }
        views.txtArtistAndAlbum?.apply {
            animate().cancel()
            visibility = if (active && text.isNullOrBlank()) View.GONE else View.VISIBLE
            alpha = 1f
        }
        views.albumGlowView?.apply {
            animate().cancel()
            visibility = if (active) View.GONE else View.VISIBLE
            alpha = 0f
        }

        restoreTextDefaults()
        resizeRadioWave(active, isCard)
    }

    private fun restoreTextDefaults() {
        val song = views.txtSongName ?: return
        (song as? AutoResizeTextView)?.autoResizeEnabled = true
        song.setTypeface(songTextNormalTypeface, Typeface.BOLD)
        if (songTextNormalSizePx > 0f) {
            song.setTextSize(TypedValue.COMPLEX_UNIT_PX, songTextNormalSizePx)
        }
        if (artistTextNormalSizePx > 0f) {
            views.txtArtistAndAlbum?.setTextSize(TypedValue.COMPLEX_UNIT_PX, artistTextNormalSizePx)
        }
    }

    private fun resizeRadioWave(active: Boolean, isCard: Boolean) {
        val wave = views.radioWaveView ?: return
        val params = wave.layoutParams ?: return
        val targetHeight = if (active) {
            val heightDp = if (isCard) FM_WAVE_CARD_HEIGHT_DP else FM_WAVE_HEIGHT_DP
            (density * heightDp).toInt()
        } else {
            radioWaveDefaultHeight.takeIf { it > 0 } ?: params.height
        }
        if (params.height != targetHeight) {
            params.height = targetHeight
            wave.layoutParams = params
        }
    }

    private companion object {
        const val FM_WAVE_HEIGHT_DP = 72f
        const val FM_WAVE_CARD_HEIGHT_DP = 52f
    }
}
