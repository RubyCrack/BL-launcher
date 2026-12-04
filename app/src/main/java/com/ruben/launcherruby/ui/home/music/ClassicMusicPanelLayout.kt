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
        ring.setStrokeWidthDp(if(ringActive) 8.5f else 10f)
        resize(controls,if(ringActive) 72 else if(panoramic && !radio) 68 else if(roomy && !radio) 72 else 64,false)
        resize(play,if(ringActive) 50 else if(panoramic) 68 else if(roomy) 72 else 64)
        resize(previous,if(radio) 64 else if(ringActive) 48 else if(panoramic || roomy) 56 else 52)
        resize(following,if(radio) 64 else if(ringActive) 48 else if(panoramic || roomy) 56 else 52)
        modes.forEach { resize(it,if(ringActive && panoramic) 52 else if(panoramic || roomy) 56 else 52) }
        // Keep 16dp of visible wave after its two 6dp margins; size album early to compute available width.
        val size=if(panoramic) {
            minOf(contentHeight, dp(164)).coerceAtLeast(1)
        } else {
            minOf(dp(if(roomy) 124 else 112),(measuredHeight-paddingTop-paddingBottom-dp(72)-if(wave.visibility==VISIBLE) dp(28) else 0).coerceAtLeast(1))
        }
        val availableRight=contentWidth-size-dp(12)
        val ringTimesFlanking=panoramic && ringActive && availableRight>=dp(420)
        val controlParams=controls.layoutParams as LayoutParams
        val targetMaxWidth=dp(if(ringTimesFlanking) 256 else if(ringActive && panoramic) 320 else 260)
        val targetControlMargin=dp(if(ringTimesFlanking) 48 else 6)
        if(controlParams.matchConstraintMaxWidth!=targetMaxWidth ||
            controlParams.marginStart!=targetControlMargin || controlParams.marginEnd!=targetControlMargin) {
            controlParams.matchConstraintMaxWidth=targetMaxWidth
            controlParams.marginStart=targetControlMargin
            controlParams.marginEnd=targetControlMargin
            controls.layoutParams=controlParams
            changed=true
        }
        val defaultTopSpace=(measuredHeight-paddingTop-paddingBottom-controlParams.height-dp(8)).coerceAtLeast(1)
        val compact=defaultTopSpace<dp(90)
        val targetBottomMargin=dp(if(ringActive && panoramic) 4 else if(compact) 4 else 8)
        if(controlParams.bottomMargin!=targetBottomMargin) {
            controlParams.bottomMargin=targetBottomMargin
            controls.layoutParams=controlParams
            changed=true
        }
        val topSpace=(measuredHeight-paddingTop-paddingBottom-controlParams.height-targetBottomMargin).coerceAtLeast(1)
        val timeSize=(if(panoramic) 16f else if(compact) 12f else if(roomy) 15f else 13.5f)*resources.displayMetrics.scaledDensity
        if(time.textSize!=timeSize || total.textSize!=timeSize) {
            time.setTextSize(TypedValue.COMPLEX_UNIT_PX,timeSize); total.setTextSize(TypedValue.COMPLEX_UNIT_PX,timeSize); changed=true
        }
        val barHeight=dp(if(panoramic) 18 else 14)
        for(bar in listOf(lineProgress, blockProgress)) {
            val lp=bar.layoutParams as android.widget.FrameLayout.LayoutParams
            val targetTop=if(panoramic) 0 else dp(6)
            if(lp.height!=barHeight || lp.topMargin!=targetTop) {
                lp.height=barHeight; lp.topMargin=targetTop; bar.layoutParams=lp; changed=true
            }
        }
        val laneHeight=if(seek.visibility==VISIBLE) dp(if(panoramic) 44 else if(compact) 44 else 48)
            else if(ringTimesFlanking) dp(36)
            else if(time.visibility==VISIBLE) time.lineHeight else 0
        var textSize=if(compact) 18f*resources.displayMetrics.scaledDensity else if(roomy) 32f*resources.displayMetrics.scaledDensity else titleSize
        if(title.textSize!=textSize) { title.setTextSize(TypedValue.COMPLEX_UNIT_PX,textSize); changed=true }
        if(compact && seek.visibility==VISIBLE && title.lineHeight+laneHeight>topSpace) {
            val budget=(topSpace-laneHeight).coerceAtLeast(1)
            val fitted=(textSize*((budget-1).coerceAtLeast(1).toFloat()/title.lineHeight.coerceAtLeast(1))).coerceAtLeast(13f*resources.displayMetrics.density)
            if(title.textSize!=fitted) { title.setTextSize(TypedValue.COMPLEX_UNIT_PX,fitted); changed=true }
        }
        for((view,size) in listOf(artist to if(roomy) 22f else 18f,next to if(roomy) 18f else 16f)) {
            val target=size*resources.displayMetrics.scaledDensity
            if(view.textSize!=target) { view.setTextSize(TypedValue.COMPLEX_UNIT_PX,target); changed=true }
        }
        fun show(view: View, visible: Boolean) {
            val target=if(visible) VISIBLE else GONE
            if(view.visibility!=target) { view.visibility=target; changed=true }
        }
        show(timeline,laneHeight>0)
        val laneParams=timeline.layoutParams as LayoutParams
        val expandedTimeline=(roomy || panoramic) && seek.visibility==VISIBLE
        val centeredTimeline=expandedTimeline && !panoramic && topSpace>=dp(124)+laneHeight+dp(6)
        val ringTimesAbove=panoramic && ringActive && !ringTimesFlanking
        val timelineEnd=when {
            expandedTimeline -> LayoutParams.PARENT_ID
            ringTimesAbove -> R.id.controlsLayout
            else -> R.id.txtSongName
        }
        val timelineBias=if(ringTimesFlanking) .5f else if(expandedTimeline && panoramic) .55f else if(expandedTimeline || ringTimesAbove) 1f else .75f
        val timelineStart=if(centeredTimeline) LayoutParams.PARENT_ID else LayoutParams.UNSET
        val timelineAfter=if(centeredTimeline) LayoutParams.UNSET else R.id.cardAlbum
        val timelineMargin=if(centeredTimeline) 0 else dp(12)
        val timelineEndToEnd=when {
            ringTimesFlanking -> LayoutParams.UNSET
            ringTimesAbove -> R.id.controlsLayout
            else -> timelineEnd
        }
        val timelineEndToStart=if(ringTimesFlanking) R.id.btnRepeat else LayoutParams.UNSET
        val timelineStartAnchor=if(ringTimesAbove) R.id.controlsLayout else if(ringTimesFlanking) LayoutParams.UNSET else timelineStart
        val timelineAfterAnchor=when {
            ringTimesFlanking -> R.id.btnShuffle
            ringTimesAbove -> LayoutParams.UNSET
            else -> timelineAfter
        }
        val timelineTopToTop=if(ringTimesFlanking) R.id.controlsLayout else LayoutParams.UNSET
        val timelineTopToBottom=if(ringTimesFlanking) LayoutParams.UNSET else R.id.classicMusicMetadataBottom
        val timelineBottomToTop=if(ringTimesFlanking) LayoutParams.UNSET else R.id.controlsLayout
        val timelineBottomToBottom=if(ringTimesFlanking) R.id.controlsLayout else LayoutParams.UNSET
        val timelineStartMargin=if(ringTimesFlanking) dp(6) else if(ringTimesAbove) dp(8) else timelineMargin
        val timelineEndMargin=if(ringTimesFlanking) dp(6) else if(ringTimesAbove) dp(8) else 0
        val gap=if(ringTimesFlanking) 0 else if(panoramic && seek.visibility==VISIBLE) dp(8) else if(compact) (topSpace-title.lineHeight-laneHeight).coerceIn(0,dp(4)) else dp(4)
        val bottomGap=if(ringTimesFlanking) 0 else if(compact && !panoramic) 0 else dp(2)
        if(laneParams.endToEnd!=timelineEndToEnd || laneParams.endToStart!=timelineEndToStart ||
            laneParams.verticalBias!=timelineBias || laneParams.startToStart!=timelineStartAnchor ||
            laneParams.startToEnd!=timelineAfterAnchor || laneParams.topToTop!=timelineTopToTop ||
            laneParams.topToBottom!=timelineTopToBottom || laneParams.bottomToTop!=timelineBottomToTop ||
            laneParams.bottomToBottom!=timelineBottomToBottom || laneParams.marginStart!=timelineStartMargin ||
            laneParams.marginEnd!=timelineEndMargin || laneParams.height!=laneHeight ||
            laneParams.topMargin!=gap || laneParams.bottomMargin!=bottomGap) {
            laneParams.endToEnd=timelineEndToEnd; laneParams.endToStart=timelineEndToStart
            laneParams.verticalBias=timelineBias
            laneParams.startToStart=timelineStartAnchor; laneParams.startToEnd=timelineAfterAnchor
            laneParams.topToTop=timelineTopToTop; laneParams.topToBottom=timelineTopToBottom
            laneParams.bottomToTop=timelineBottomToTop; laneParams.bottomToBottom=timelineBottomToBottom
            laneParams.marginStart=timelineStartMargin; laneParams.marginEnd=timelineEndMargin
            laneParams.height=laneHeight; laneParams.topMargin=gap; laneParams.bottomMargin=bottomGap
            timeline.layoutParams=laneParams; changed=true
        }
        val timeGravity=if(ringTimesFlanking) android.view.Gravity.CENTER_VERTICAL else android.view.Gravity.BOTTOM
        for((tv, horiz) in listOf(time to android.view.Gravity.START, total to android.view.Gravity.END)) {
            val lp=tv.layoutParams as android.widget.FrameLayout.LayoutParams
            val targetGravity=timeGravity or horiz
            if(lp.gravity!=targetGravity) {
                lp.gravity=targetGravity; tv.layoutParams=lp; changed=true
            }
        }
        val metadataSpace=topSpace-(if(ringTimesFlanking) 0 else laneHeight+gap+bottomGap)
        val showArtist=artist.text.isNotBlank() && metadataSpace>=title.lineHeight+dp(3)+artist.lineHeight
        show(artist,showArtist)
        show(nextSlot,next.visibility==VISIBLE && metadataSpace>=title.lineHeight+(if(showArtist) dp(3)+artist.lineHeight else 0)+dp(2)+next.lineHeight)
        val albumParams=album.layoutParams as LayoutParams
        val targetAlbumBottom=if(panoramic) LayoutParams.PARENT_ID else LayoutParams.UNSET
        if(albumParams.bottomToBottom!=targetAlbumBottom) {
            albumParams.bottomToBottom=targetAlbumBottom
            album.layoutParams=albumParams; changed=true
        }
        val shuffle=modes.first()
        val shuffleParams=shuffle.layoutParams as LayoutParams
        val targetShuffleStart=if(panoramic) LayoutParams.UNSET else LayoutParams.PARENT_ID
        val targetShuffleAfter=if(panoramic) R.id.cardAlbum else LayoutParams.UNSET
        val targetShuffleMargin=if(panoramic) dp(12) else 0
        if(shuffleParams.startToStart!=targetShuffleStart || shuffleParams.startToEnd!=targetShuffleAfter ||
            shuffleParams.marginStart!=targetShuffleMargin) {
            shuffleParams.startToStart=targetShuffleStart
            shuffleParams.startToEnd=targetShuffleAfter
            shuffleParams.marginStart=targetShuffleMargin
            shuffle.layoutParams=shuffleParams; changed=true
        }
        // Keep 16dp of visible wave after its two 6dp margins; album size matches the panoramic/normal target.
        val finalAlbumSize=if(panoramic) size else minOf(dp(if(roomy) 124 else 112),(topSpace-if(wave.visibility==VISIBLE) dp(28) else 0).coerceAtLeast(1))
        if(album.layoutParams.width!=finalAlbumSize || album.layoutParams.height!=finalAlbumSize) {
            album.layoutParams=album.layoutParams.apply { width=finalAlbumSize; height=finalAlbumSize }; changed=true
        }
        if(changed) super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }

    private fun dp(value: Int)=(value*resources.displayMetrics.density+.5f).toInt()
}
