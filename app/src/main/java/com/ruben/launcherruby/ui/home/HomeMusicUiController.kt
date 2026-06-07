package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import com.ruben.launcherruby.ui.views.HorizontalFillProgressView
import com.ruben.launcherruby.ui.views.PillProgressView

class HomeMusicUiController {
    private var musicProgress: ProgressBar? = null
    private var musicProgressBlock: HorizontalFillProgressView? = null
    private var musicProgressRing: PillProgressView? = null
    private var albumCard: View? = null
    private var txtTimeCurrent: View? = null
    private var txtTimeTotal: View? = null
    private var btnPlayPause: View? = null
    private var controlsLayout: View? = null
    private var btnPrev: View? = null
    private var btnNext: View? = null
    private var isCardLayout = false

    data class MusicViews(
        val musicProgress: ProgressBar?,
        val musicProgressBlock: HorizontalFillProgressView?,
        val musicProgressRing: PillProgressView?,
        val albumCard: View?,
        val txtTimeCurrent: View?,
        val txtTimeTotal: View?,
        val btnPlayPause: View?,
        val controlsLayout: View?,
        val btnPrev: View?,
        val btnNext: View?
    )

    fun bindViews(views: MusicViews, isCardLayout: Boolean) {
        this.musicProgress = views.musicProgress
        this.musicProgressBlock = views.musicProgressBlock
        this.musicProgressRing = views.musicProgressRing
        this.albumCard = views.albumCard
        this.txtTimeCurrent = views.txtTimeCurrent
        this.txtTimeTotal = views.txtTimeTotal
        this.btnPlayPause = views.btnPlayPause
        this.controlsLayout = views.controlsLayout
        this.btnPrev = views.btnPrev
        this.btnNext = views.btnNext
        this.isCardLayout = isCardLayout
    }

    fun updateControls(
        isRadio: Boolean,
        isNativeRadioWithoutArtwork: Boolean,
        usesSkip: Boolean,
        style: String,
        playing: Boolean
    ) {
        musicProgress?.visibility = if (isRadio || style != STYLE_LINE) View.GONE else View.VISIBLE
        musicProgressBlock?.visibility = if (isRadio || style != STYLE_BLOCK) View.GONE else View.VISIBLE
        musicProgressRing?.visibility = if (isRadio || style != STYLE_RING) View.GONE else View.VISIBLE
        adjustCardAlbumForStyle(style)
        txtTimeCurrent?.visibility = if (isRadio) View.GONE else View.VISIBLE
        txtTimeTotal?.visibility = if (isRadio) View.GONE else View.VISIBLE
        btnPlayPause?.visibility = if (isRadio) View.GONE else View.VISIBLE

        val playIcon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        (btnPlayPause as? ImageView)?.setImageResource(playIcon)

        controlsLayout?.visibility = if (!isRadio || usesSkip || isNativeRadioWithoutArtwork) View.VISIBLE else View.GONE
        updatePreviousNextButtons(isRadio, usesSkip, isNativeRadioWithoutArtwork)
    }

    private fun adjustCardAlbumForStyle(style: String) {
        if (!isCardLayout) return
        val params = albumCard?.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return
        val targetPercent = if (style == STYLE_RING) CARD_ALBUM_RING_WIDTH_PERCENT else CARD_ALBUM_DEFAULT_WIDTH_PERCENT
        if (params.matchConstraintPercentWidth == targetPercent) return
        params.matchConstraintPercentWidth = targetPercent
        albumCard?.layoutParams = params
    }

    private fun updatePreviousNextButtons(isRadio: Boolean, usesSkip: Boolean, isNativeRadioWithoutArtwork: Boolean) {
        if (!isRadio || usesSkip || isNativeRadioWithoutArtwork) {
            btnPrev?.visibility = View.VISIBLE
            btnNext?.visibility = View.VISIBLE
        } else {
            btnPrev?.visibility = View.GONE
            btnNext?.visibility = View.GONE
        }
    }

    private companion object {
        private const val STYLE_LINE = "line"
        private const val STYLE_BLOCK = "block"
        private const val STYLE_RING = "ring"
        private const val CARD_ALBUM_DEFAULT_WIDTH_PERCENT = 0.44f
        private const val CARD_ALBUM_RING_WIDTH_PERCENT = 0.50f
    }
}
