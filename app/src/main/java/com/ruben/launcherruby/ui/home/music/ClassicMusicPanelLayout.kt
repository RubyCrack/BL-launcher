package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.ruben.launcherruby.R

/** Keeps the Classic timeline and metadata clear of the larger transport targets. */
class ClassicMusicPanelLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : ConstraintLayout(context, attrs, defStyleAttr) {
    private lateinit var album: View
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var next: TextView
    private lateinit var nextSlot: View
    private lateinit var timeline: View
    private lateinit var seek: View
    private lateinit var lineProgress: View
    private lateinit var blockProgress: View
    private lateinit var ring: com.ruben.launcherruby.ui.views.PillProgressView
    private lateinit var time: TextView
    private lateinit var total: TextView
    private lateinit var controls: View
    private lateinit var selector: View
    private lateinit var playlists: View
    private lateinit var wave: View
    private lateinit var play: View
    private lateinit var previous: View
    private lateinit var following: View
    private lateinit var modes: List<View>
    private var titleSize = 0f

    override fun onFinishInflate() {
        super.onFinishInflate()
        album=findViewById(R.id.cardAlbum); title=findViewById(R.id.txtSongName)
        artist=findViewById(R.id.txtArtistAndAlbum); next=findViewById(R.id.txtNextTrack)
        nextSlot=findViewById(R.id.classicNextTrackSlot); timeline=findViewById(R.id.classicTimeline)
        seek=findViewById(R.id.progressContainer)
        lineProgress=findViewById(R.id.musicProgress)
        blockProgress=findViewById(R.id.musicProgressBlock)
        ring=findViewById(R.id.musicProgressRing)
        time=findViewById(R.id.txtTimeCurrent)
        time.fontFeatureSettings="tnum"
        total=findViewById(R.id.txtTimeTotal)
        total.fontFeatureSettings="tnum"
        controls=findViewById(R.id.controlsLayout); wave=findViewById(R.id.radioWaveView)
        selector=findViewById(R.id.btnSelectorMusica)
        playlists=findViewById(R.id.btnSpotifyPlaylists)
        play=findViewById(R.id.btnPlayPause); previous=findViewById(R.id.btnPrev); following=findViewById(R.id.btnNext)
        modes=listOf(findViewById(R.id.btnShuffle),findViewById(R.id.btnRepeat))
        titleSize=title.textSize
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
        if(!::album.isInitialized) return
        var changed=false
        val contentWidth=measuredWidth-paddingLeft-paddingRight
        val contentHeight=measuredHeight-paddingTop-paddingBottom
        val panoramic=contentWidth>contentHeight*2.5f
        val roomy=contentWidth>=dp(440) && contentHeight>=dp(228)
        val radio=play.visibility==GONE
        val ringActive=ring.visibility==VISIBLE && seek.visibility!=VISIBLE && !radio
        fun resize(view: View, size: Int, square: Boolean=true) {
            val target=dp(size)
            if(view.layoutParams.height!=target || (square && view.layoutParams.width!=target)) {
                view.layoutParams=view.layoutParams.apply { height=target; if(square) width=target }; changed=true
            }
        }
        val compactTransport=contentHeight<dp(124)
        val playSize = if (compactTransport || ringActive || contentWidth < dp(292)) 56 else if (roomy) 64 else 60
        val sideSize = if (radio && !compactTransport) 64 else 56
        ring.setStrokeWidthDp(if (contentWidth < dp(310)) 6f else 8.5f)
        resize(controls, if (ringActive) playSize + 24 else if (radio) sideSize else playSize, false)
        resize(play, playSize)
        resize(previous, sideSize)
        resize(following, sideSize)
        modes.forEach { resize(it, 56) }
        val controlParams=controls.layoutParams as LayoutParams
        val defaultTopSpace=(contentHeight-controlParams.height-dp(8)).coerceAtLeast(1)
        val compact=defaultTopSpace<dp(90)
        val targetBottomMargin=dp(if(compactTransport) 0 else if((ringActive && panoramic) || compact) 4 else 8)
        val topSpace=(contentHeight-controlParams.height-targetBottomMargin).coerceAtLeast(1)
        // The wave needs 16dp below the album plus its two 6dp margins.
        val waveVisible=wave.visibility==VISIBLE
        val fullHeightAlbumSize=minOf(contentHeight, dp(164)).coerceAtLeast(1)
        val ringTimesFlanking=panoramic && ringActive && (contentWidth-fullHeightAlbumSize-dp(12))>=dp(420)
        val hasSeek = seek.visibility == VISIBLE
        val splitTimeline = panoramic && hasSeek && topSpace < dp(86)
        val laneHeight=if(radio) 0
            else if(hasSeek) dp(56)
            else if(ringTimesFlanking) dp(36)
            else if(time.visibility==VISIBLE) time.lineHeight else 0
        val minRadioRight=dp(if(compactTransport) 120 else 264)
        val waveInline=waveVisible && (panoramic || compactTransport) &&
            (ringTimesFlanking || (radio && contentWidth-fullHeightAlbumSize>=minRadioRight))
        val fullHeightAlbum=waveInline || (panoramic && !waveVisible)
        val timelineBeforeActions = topSpace - laneHeight - dp(2) < dp(56)
        val reserveTimes = !fullHeightAlbum && timelineBeforeActions && total.visibility == VISIBLE
        val timelineInset = dp(if (reserveTimes) 6 else 12)
        val albumSize=if(fullHeightAlbum) {
            fullHeightAlbumSize
        } else {
            val size = minOf(dp(if(roomy) 124 else 112),(topSpace-if(waveVisible) dp(28) else 0).coerceAtLeast(1))
            if (reserveTimes) minOf(size, albumWidthBesideTimes(contentWidth, timelineInset)) else size
        }
        val targetMaxWidth=dp(if(ringTimesFlanking) 256 else if(ringActive && panoramic) 320 else 260)
        val targetControlMargin=dp(if(ringTimesFlanking) 48 else if(contentWidth < dp(308)) 0 else 6)
        if(controlParams.matchConstraintMaxWidth!=targetMaxWidth ||
            controlParams.marginStart!=targetControlMargin || controlParams.marginEnd!=targetControlMargin ||
            controlParams.bottomMargin!=targetBottomMargin) {
            controlParams.matchConstraintMaxWidth=targetMaxWidth
            controlParams.marginStart=targetControlMargin
            controlParams.marginEnd=targetControlMargin
            controlParams.bottomMargin=targetBottomMargin
            controls.layoutParams=controlParams
            changed=true
        }
        val timeSize=16f*resources.displayMetrics.scaledDensity
        if(time.textSize!=timeSize || total.textSize!=timeSize) {
            time.setTextSize(TypedValue.COMPLEX_UNIT_PX,timeSize); total.setTextSize(TypedValue.COMPLEX_UNIT_PX,timeSize); changed=true
        }
        val reservedForWave=if(waveInline) dp(if(compactTransport) 20 else 32) else 0
        val barHeight=dp(if(compactTransport) 6 else if(panoramic) 18 else 14)
        val barTop=if(compactTransport || panoramic) 0 else dp(6)
        val lineLp=lineProgress.layoutParams as android.widget.FrameLayout.LayoutParams
        if(lineLp.height!=barHeight || lineLp.topMargin!=barTop) {
            lineLp.height=barHeight; lineLp.topMargin=barTop; lineProgress.layoutParams=lineLp; changed=true
        }
        val blockLp=blockProgress.layoutParams as android.widget.FrameLayout.LayoutParams
        if(blockLp.height!=barHeight || blockLp.topMargin!=barTop) {
            blockLp.height=barHeight; blockLp.topMargin=barTop; blockProgress.layoutParams=blockLp; changed=true
        }
        val baseTitleSize=if(compact || contentWidth<dp(320)) 18f*resources.displayMetrics.scaledDensity else if(roomy) 32f*resources.displayMetrics.scaledDensity else titleSize
        val currentSize=title.textSize
        val estimatedLineHeight=if(currentSize>0f && title.lineHeight>0) {
            title.lineHeight.toFloat()*(baseTitleSize/currentSize)
        } else {
            title.lineHeight.toFloat()
        }
        val targetTitleSize=if(!splitTimeline && compact && (hasSeek || waveInline) && estimatedLineHeight+laneHeight+reservedForWave>topSpace) {
            val budget=(topSpace-laneHeight-reservedForWave).coerceAtLeast(1)
            (baseTitleSize*((budget-1).coerceAtLeast(1).toFloat()/estimatedLineHeight.coerceAtLeast(1f))).coerceAtLeast(13f*resources.displayMetrics.density)
        } else {
            baseTitleSize
        }
        if(kotlin.math.abs(currentSize-targetTitleSize)>0.5f) {
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX,targetTitleSize); changed=true
        }
        val artistSize=(if(roomy) 22f else 18f)*resources.displayMetrics.scaledDensity
        if(artist.textSize!=artistSize) { artist.setTextSize(TypedValue.COMPLEX_UNIT_PX,artistSize); changed=true }
        val nextSize=(if(roomy) 18f else 16f)*resources.displayMetrics.scaledDensity
        if(next.textSize!=nextSize) { next.setTextSize(TypedValue.COMPLEX_UNIT_PX,nextSize); changed=true }
        fun show(view: View, visible: Boolean) {
            val target=if(visible) VISIBLE else GONE
            if(view.visibility!=target) { view.visibility=target; changed=true }
        }
        show(timeline,laneHeight>0)
        val laneParams=timeline.layoutParams as LayoutParams
        val expandedTimeline=(roomy || panoramic) && hasSeek
        val titleParams = title.layoutParams as LayoutParams
        val titleEnd = if (splitTimeline) R.id.classicTimeline else R.id.btnSpotifyPlaylists
        if (titleParams.endToStart != titleEnd) {
            titleParams.endToStart = titleEnd
            title.layoutParams = titleParams
            changed = true
        }
        val centeredTimeline=expandedTimeline && !panoramic && topSpace>=dp(124)+laneHeight+dp(6)
        val ringTimesAbove=panoramic && ringActive && !ringTimesFlanking
        val placement = when {
            ringTimesFlanking -> TimelinePlacement(
                startToStart = LayoutParams.UNSET,
                startToEnd = R.id.btnShuffle,
                endToEnd = LayoutParams.UNSET,
                endToStart = R.id.btnRepeat,
                topToTop = R.id.controlsLayout,
                topToBottom = LayoutParams.UNSET,
                bottomToTop = LayoutParams.UNSET,
                bottomToBottom = R.id.controlsLayout,
                bias = .5f,
                marginStart = dp(6),
                marginEnd = dp(6)
            )
            ringTimesAbove -> TimelinePlacement(
                startToStart = R.id.controlsLayout,
                startToEnd = LayoutParams.UNSET,
                endToEnd = R.id.controlsLayout,
                endToStart = LayoutParams.UNSET,
                topToTop = LayoutParams.UNSET,
                topToBottom = R.id.classicMusicMetadataBottom,
                bottomToTop = R.id.controlsLayout,
                bottomToBottom = LayoutParams.UNSET,
                bias = 1f,
                marginStart = dp(8),
                marginEnd = dp(8)
            )
            splitTimeline -> TimelinePlacement(
                startToStart = LayoutParams.UNSET, startToEnd = LayoutParams.UNSET,
                endToEnd = LayoutParams.UNSET, endToStart = R.id.btnSpotifyPlaylists,
                topToTop = LayoutParams.PARENT_ID, topToBottom = LayoutParams.UNSET,
                bottomToTop = R.id.controlsLayout, bottomToBottom = LayoutParams.UNSET,
                bias = 1f, marginStart = 0, marginEnd = dp(6)
            )
            else -> TimelinePlacement(
                startToStart = if(centeredTimeline) LayoutParams.PARENT_ID else LayoutParams.UNSET,
                startToEnd = if(centeredTimeline) LayoutParams.UNSET else R.id.cardAlbum,
                endToEnd = if (timelineBeforeActions) LayoutParams.UNSET else LayoutParams.PARENT_ID,
                endToStart = if (timelineBeforeActions) R.id.btnSpotifyPlaylists else LayoutParams.UNSET,
                topToTop = LayoutParams.UNSET,
                topToBottom = R.id.classicMusicMetadataBottom,
                bottomToTop = R.id.controlsLayout,
                bottomToBottom = LayoutParams.UNSET,
                bias = if(expandedTimeline && panoramic) .55f else if(expandedTimeline) 1f else .75f,
                marginStart = if(centeredTimeline) 0 else timelineInset,
                marginEnd = 0
            )
        }
        val gap=if(ringTimesFlanking || compactTransport || splitTimeline) 0 else if(panoramic && seek.visibility==VISIBLE) dp(8) else if(compact) (topSpace-title.lineHeight-laneHeight).coerceIn(0,dp(4)) else dp(4)
        val bottomGap=if(ringTimesFlanking || compactTransport) 0 else if(compact && !panoramic) 0 else dp(2)
        val laneWidth = if (splitTimeline) dp(128) else 0
        if(laneParams.width != laneWidth || laneParams.endToEnd!=placement.endToEnd || laneParams.endToStart!=placement.endToStart ||
            laneParams.verticalBias!=placement.bias || laneParams.startToStart!=placement.startToStart ||
            laneParams.startToEnd!=placement.startToEnd || laneParams.topToTop!=placement.topToTop ||
            laneParams.topToBottom!=placement.topToBottom || laneParams.bottomToTop!=placement.bottomToTop ||
            laneParams.bottomToBottom!=placement.bottomToBottom || laneParams.marginStart!=placement.marginStart ||
            laneParams.marginEnd!=placement.marginEnd || laneParams.height!=laneHeight ||
            laneParams.topMargin!=gap || laneParams.bottomMargin!=bottomGap) {
            laneParams.endToEnd=placement.endToEnd; laneParams.endToStart=placement.endToStart
            laneParams.verticalBias=placement.bias
            laneParams.startToStart=placement.startToStart; laneParams.startToEnd=placement.startToEnd
            laneParams.topToTop=placement.topToTop; laneParams.topToBottom=placement.topToBottom
            laneParams.bottomToTop=placement.bottomToTop; laneParams.bottomToBottom=placement.bottomToBottom
            laneParams.marginStart=placement.marginStart; laneParams.marginEnd=placement.marginEnd
            laneParams.width=laneWidth; laneParams.height=laneHeight; laneParams.topMargin=gap; laneParams.bottomMargin=bottomGap
            timeline.layoutParams=laneParams; changed=true
        }
        val timeGravity=if(ringTimesFlanking) android.view.Gravity.CENTER_VERTICAL else android.view.Gravity.BOTTOM
        val timeTargetGravity=timeGravity or android.view.Gravity.START
        val timeLp=time.layoutParams as android.widget.FrameLayout.LayoutParams
        if(timeLp.gravity!=timeTargetGravity) { timeLp.gravity=timeTargetGravity; time.layoutParams=timeLp; changed=true }
        val totalTargetGravity=timeGravity or android.view.Gravity.END
        val totalLp=total.layoutParams as android.widget.FrameLayout.LayoutParams
        if(totalLp.gravity!=totalTargetGravity) { totalLp.gravity=totalTargetGravity; total.layoutParams=totalLp; changed=true }
        val metadataSpace=topSpace-(if(ringTimesFlanking || splitTimeline) 0 else laneHeight+gap+bottomGap)-reservedForWave
        val showArtist=artist.text.isNotBlank() && metadataSpace>=title.lineHeight+dp(3)+artist.lineHeight
        show(artist,showArtist)
        show(nextSlot,next.visibility==VISIBLE && metadataSpace>=title.lineHeight+(if(showArtist) dp(3)+artist.lineHeight else 0)+dp(2)+next.lineHeight)
        val albumParams=album.layoutParams as LayoutParams
        val targetAlbumBottom=if(fullHeightAlbum) LayoutParams.PARENT_ID else LayoutParams.UNSET
        if(albumParams.bottomToBottom!=targetAlbumBottom) {
            albumParams.bottomToBottom=targetAlbumBottom
            album.layoutParams=albumParams; changed=true
        }
        val shuffle=modes.first()
        val shuffleParams=shuffle.layoutParams as LayoutParams
        val anchorAfterAlbum=panoramic || waveInline
        val targetShuffleStart=if(anchorAfterAlbum) LayoutParams.UNSET else LayoutParams.PARENT_ID
        val targetShuffleAfter=if(anchorAfterAlbum) R.id.cardAlbum else LayoutParams.UNSET
        val targetShuffleMargin=if(anchorAfterAlbum) dp(12) else 0
        if(shuffleParams.startToStart!=targetShuffleStart || shuffleParams.startToEnd!=targetShuffleAfter ||
            shuffleParams.marginStart!=targetShuffleMargin) {
            shuffleParams.startToStart=targetShuffleStart
            shuffleParams.startToEnd=targetShuffleAfter
            shuffleParams.marginStart=targetShuffleMargin
            shuffle.layoutParams=shuffleParams; changed=true
        }
        if(albumParams.width!=albumSize || albumParams.height!=albumSize) {
            albumParams.width=albumSize; albumParams.height=albumSize
            album.layoutParams=albumParams; changed=true
        }
        val waveParams=wave.layoutParams as LayoutParams
        val waveStartToStart=if(waveInline) LayoutParams.UNSET else LayoutParams.PARENT_ID
        val waveStartToEnd=if(waveInline) R.id.cardAlbum else LayoutParams.UNSET
        val waveTopToBottom=if(waveInline) R.id.classicMusicMetadataBottom else R.id.cardAlbum
        val waveMarginStart=if(waveInline) dp(12) else 0
        val waveMarginV=if(waveInline) dp(2) else dp(6)
        if(waveParams.startToStart!=waveStartToStart || waveParams.startToEnd!=waveStartToEnd ||
            waveParams.endToEnd!=LayoutParams.PARENT_ID || waveParams.topToBottom!=waveTopToBottom ||
            waveParams.bottomToTop!=R.id.controlsLayout || waveParams.marginStart!=waveMarginStart ||
            waveParams.topMargin!=waveMarginV || waveParams.bottomMargin!=waveMarginV) {
            waveParams.startToStart=waveStartToStart; waveParams.startToEnd=waveStartToEnd
            waveParams.endToEnd=LayoutParams.PARENT_ID; waveParams.topToBottom=waveTopToBottom
            waveParams.bottomToTop=R.id.controlsLayout; waveParams.marginStart=waveMarginStart
            waveParams.topMargin=waveMarginV; waveParams.bottomMargin=waveMarginV
            wave.layoutParams=waveParams; changed=true
        }
        if(changed) super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }

    private fun albumWidthBesideTimes(contentWidth: Int, inset: Int): Int {
        // Both labels use tabular figures. Budget for the duration twice to avoid resizing at 10:00.
        val labelWidth = kotlin.math.ceil(total.paint.measureText(total.text, 0, total.length())).toInt()
        val playlistWidth = if (playlists.visibility == GONE) 0 else
            playlists.measuredWidth + (playlists.layoutParams as LayoutParams).marginEnd
        val room = contentWidth - selector.measuredWidth - playlistWidth - inset - 2 * labelWidth - dp(4)
        return room.coerceAtLeast(dp(34)) // 30dp app icon with its 4dp inset.
    }

    private fun dp(value: Int)=(value*resources.displayMetrics.density+.5f).toInt()

    private data class TimelinePlacement(
        val startToStart: Int,
        val startToEnd: Int,
        val endToEnd: Int,
        val endToStart: Int,
        val topToTop: Int,
        val topToBottom: Int,
        val bottomToTop: Int,
        val bottomToBottom: Int,
        val bias: Float,
        val marginStart: Int,
        val marginEnd: Int
    )
}
