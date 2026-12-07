package com.ruben.launcherruby.ui.home.music

import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.views.HorizontalFillProgressView
import com.ruben.launcherruby.ui.views.MiniEqualizerView
import com.ruben.launcherruby.ui.views.PillProgressView

class HomeMusicUiController {
    private var musicProgress: ProgressBar? = null
    private var musicProgressBlock: HorizontalFillProgressView? = null
    private var musicProgressRing: PillProgressView? = null
    private var musicProgressContainer: View? = null
    private var albumCard: View? = null
    private var txtTimeCurrent: View? = null
    private var txtTimeTotal: View? = null
    private var btnPlayPause: View? = null
    private var controlsLayout: View? = null
    private var btnPrev: View? = null
    private var btnNext: View? = null
    private var btnSelectorMusica: View? = null
    private var isCardLayout = false
    private var lastPlayIconRes: Int? = null
    private var lastPlayPlaying: Boolean? = null

    fun clear() {
        musicProgress = null
        musicProgressBlock = null
        musicProgressRing = null
        musicProgressContainer = null
        albumCard = null
        txtTimeCurrent = null
        txtTimeTotal = null
        btnPlayPause = null
        controlsLayout = null
        btnPrev = null
        btnNext = null
        btnSelectorMusica = null
        lastPlayIconRes = null
        lastPlayPlaying = null
    }

    data class MusicViews(
        val musicProgress: ProgressBar?,
        val musicProgressBlock: HorizontalFillProgressView?,
        val musicProgressRing: PillProgressView?,
        val musicProgressContainer: View? = null,
        val albumCard: View?,
        val txtTimeCurrent: View?,
        val txtTimeTotal: View?,
        val btnPlayPause: View?,
        val controlsLayout: View?,
        val btnPrev: View?,
        val btnNext: View?,
        val btnSelectorMusica: View? = null
    )

    fun bindViews(views: MusicViews, isCardLayout: Boolean) {
        this.musicProgress = views.musicProgress
        this.musicProgressBlock = views.musicProgressBlock
        this.musicProgressRing = views.musicProgressRing
        this.musicProgressContainer = views.musicProgressContainer
        this.albumCard = views.albumCard
        this.txtTimeCurrent = views.txtTimeCurrent
        this.txtTimeTotal = views.txtTimeTotal
        this.btnPlayPause = views.btnPlayPause
        this.controlsLayout = views.controlsLayout
        this.btnPrev = views.btnPrev
        this.btnNext = views.btnNext
        this.btnSelectorMusica = views.btnSelectorMusica
        this.isCardLayout = isCardLayout
        lastPlayIconRes = null
        lastPlayPlaying = null
    }

    fun updateControls(
        isRadio: Boolean,
        isNativeRadioWithoutArtwork: Boolean,
        usesSkip: Boolean,
        style: String,
        durationMs: Long,
        playing: Boolean,
        radioSeeking: Boolean
    ) {
        val timeline = HomeMusicPresentationPolicy.timeline(isRadio, durationMs, style)
        musicProgress?.visibility = timeline.showLine.toVisibility()
        musicProgressBlock?.visibility = timeline.showBlock.toVisibility()
        musicProgressRing?.visibility = timeline.showRing.toVisibility()
        musicProgressContainer?.visibility = (timeline.showLine || timeline.showBlock).toVisibility()
        adjustCardAlbumForRing(timeline.showRing)
        txtTimeCurrent?.visibility = timeline.showTimes.toVisibility()
        txtTimeTotal?.visibility = timeline.showTimes.toVisibility()
        btnPlayPause?.visibility = if (isRadio) View.GONE else View.VISIBLE

        val playIcon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        if (lastPlayIconRes != playIcon) {
            (btnPlayPause as? ImageView)?.setImageResource(playIcon)
            lastPlayIconRes = playIcon
        }
        if (lastPlayPlaying != playing) {
            btnPlayPause?.let { button ->
                button.contentDescription = button.context.getString(if (playing) R.string.music_pause else R.string.music_play)
            }
            lastPlayPlaying = playing
        }
        (btnSelectorMusica as? MiniEqualizerView)?.setPlaying(playing, animate = !isRadio)

        val showControls = HomeMusicPresentationPolicy.shouldShowControls(
            isRadio = isRadio,
            isNativeRadioWithoutArtwork = isNativeRadioWithoutArtwork,
            usesSkip = usesSkip
        )
        controlsLayout?.visibility = if (showControls) View.VISIBLE else View.GONE
        updatePreviousNextButtons(showControls)
        updateStationButtonsEnabled(isRadio && radioSeeking)
        adjustRadioControls(isRadio)
    }

    private fun adjustRadioControls(isRadio: Boolean) {
        // Card and Classic reserve a flexible viewport above radio station controls.
        if (!isCardLayout && btnSelectorMusica !is MiniEqualizerView) return
        val density = controlsLayout?.resources?.displayMetrics?.density ?: return
        fun resize(view: View?, sizeDp: Int, widthToo: Boolean) {
            view ?: return
            val size = (sizeDp * density + 0.5f).toInt()
            val params = view.layoutParams ?: return
            if (params.height == size && (!widthToo || params.width == size)) return
            params.height = size
            if (widthToo) params.width = size
            view.layoutParams = params
        }
        val classicSizes=controlsLayout?.parent is ClassicMusicPanelLayout
        if (!classicSizes && (!isCardLayout || isRadio || controlsLayout?.parent !is CardMusicPanelLayout))
            resize(controlsLayout, if (isRadio || !isCardLayout) 64 else 56, false)
        fun adjustButton(button: View?) {
            if (!classicSizes) resize(button, if (isRadio) 64 else if (isCardLayout) 48 else 52, true)
            (button as? ImageView)?.scaleType = if (isRadio) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER
            val padding = ((if (isRadio) 8 else 10) * density + 0.5f).toInt()
            if (button != null && button.paddingLeft != padding) {
                button.setPadding(padding, padding, padding, padding)
            }
        }
        adjustButton(btnPrev)
        adjustButton(btnNext)
    }

    private fun adjustCardAlbumForRing(showRing: Boolean) {
        if (!isCardLayout) return
        // The stacked Card panel sizes artwork from the remaining vertical space.
        if (albumCard?.parent?.parent is CardMusicPanelLayout) return
        val params = albumCard?.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return
        val targetPercent =
            if (showRing) CARD_ALBUM_RING_WIDTH_PERCENT else CARD_ALBUM_DEFAULT_WIDTH_PERCENT
        if (params.matchConstraintPercentWidth == targetPercent) return
        params.matchConstraintPercentWidth = targetPercent
        albumCard?.layoutParams = params
    }

    private fun updatePreviousNextButtons(showControls: Boolean) {
        val visibility = if (showControls) View.VISIBLE else View.GONE
        btnPrev?.visibility = visibility
        btnNext?.visibility = visibility
    }

    private fun updateStationButtonsEnabled(seeking: Boolean) {
        val targetAlpha = if (seeking) SEEKING_BUTTON_ALPHA else 1f
        listOfNotNull(btnPrev, btnNext).forEach { button ->
            if (button.isEnabled == seeking) button.isEnabled = !seeking
            if (button.alpha != targetAlpha) button.alpha = targetAlpha
        }
    }

    private fun Boolean.toVisibility(): Int = if (this) View.VISIBLE else View.GONE

    private companion object {
        private const val CARD_ALBUM_DEFAULT_WIDTH_PERCENT = 0.30f
        private const val CARD_ALBUM_RING_WIDTH_PERCENT = 0.38f
        private const val SEEKING_BUTTON_ALPHA = 0.45f
    }
}
