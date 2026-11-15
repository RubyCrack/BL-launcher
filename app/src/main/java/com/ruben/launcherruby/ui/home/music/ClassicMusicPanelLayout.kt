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
        seek=findViewById(R.id.progressContainer); time=findViewById(R.id.txtTimeCurrent)
        total=findViewById(R.id.txtTimeTotal)
        controls=findViewById(R.id.controlsLayout); wave=findViewById(R.id.radioWaveView)
        play=findViewById(R.id.btnPlayPause); previous=findViewById(R.id.btnPrev); following=findViewById(R.id.btnNext)
        modes=listOf(findViewById(R.id.btnShuffle),findViewById(R.id.btnRepeat))
        titleSize=title.textSize
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
        if(!::album.isInitialized) return
        var changed=false
        val roomy=measuredWidth-paddingLeft-paddingRight>=dp(440) && measuredHeight-paddingTop-paddingBottom>=dp(228)
        val radio=play.visibility==GONE
        fun resize(view: View, size: Int, square: Boolean=true) {
            val target=dp(size)
            if(view.layoutParams.height!=target || (square && view.layoutParams.width!=target)) {
                view.layoutParams=view.layoutParams.apply { height=target; if(square) width=target }; changed=true
            }
        }
        resize(controls,if(roomy && !radio) 72 else 64,false)
        resize(play,if(roomy) 72 else 64)
        resize(previous,if(radio) 64 else if(roomy) 56 else 52)
        resize(following,if(radio) 64 else if(roomy) 56 else 52)
        modes.forEach { resize(it,if(roomy) 56 else 52) }
        val controlParams=controls.layoutParams as LayoutParams
        val defaultTopSpace=(measuredHeight-paddingTop-paddingBottom-controlParams.height-dp(8)).coerceAtLeast(1)
        val compact=defaultTopSpace<dp(90)
        val targetBottomMargin=dp(if(compact) 4 else 8)
        if(controlParams.bottomMargin!=targetBottomMargin) {
            controlParams.bottomMargin=targetBottomMargin
            controls.layoutParams=controlParams
            changed=true
        }
        val topSpace=(measuredHeight-paddingTop-paddingBottom-controlParams.height-targetBottomMargin).coerceAtLeast(1)
        val timeSize=(if(compact) 12f else if(roomy) 15f else 13.5f)*resources.displayMetrics.scaledDensity
        if(time.textSize!=timeSize || total.textSize!=timeSize) {
            time.setTextSize(TypedValue.COMPLEX_UNIT_PX,timeSize); total.setTextSize(TypedValue.COMPLEX_UNIT_PX,timeSize); changed=true
        }
        val laneHeight=if(seek.visibility==VISIBLE) dp(if(compact) 44 else 48)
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
        val expandedTimeline=roomy && seek.visibility==VISIBLE
        val centeredTimeline=expandedTimeline && topSpace>=dp(124)+laneHeight+dp(6)
        val timelineEnd=if(expandedTimeline) LayoutParams.PARENT_ID else R.id.txtSongName
        val timelineBias=if(expandedTimeline) 1f else .75f
        val timelineStart=if(centeredTimeline) LayoutParams.PARENT_ID else LayoutParams.UNSET
        val timelineAfter=if(centeredTimeline) LayoutParams.UNSET else R.id.cardAlbum
        val timelineMargin=if(centeredTimeline) 0 else dp(12)
        if(laneParams.endToEnd!=timelineEnd || laneParams.verticalBias!=timelineBias ||
            laneParams.startToStart!=timelineStart || laneParams.startToEnd!=timelineAfter || laneParams.marginStart!=timelineMargin) {
            laneParams.endToEnd=timelineEnd; laneParams.verticalBias=timelineBias
            laneParams.startToStart=timelineStart; laneParams.startToEnd=timelineAfter; laneParams.marginStart=timelineMargin
            timeline.layoutParams=laneParams; changed=true
        }
        val gap=if(compact) (topSpace-title.lineHeight-laneHeight).coerceIn(0,dp(4)) else dp(4)
        if(laneParams.height!=laneHeight || laneParams.topMargin!=gap || laneParams.bottomMargin!=if(compact) 0 else dp(2)) {
            laneParams.height=laneHeight; laneParams.topMargin=gap; laneParams.bottomMargin=if(compact) 0 else dp(2)
            timeline.layoutParams=laneParams; changed=true
        }
        val metadataSpace=topSpace-laneHeight-gap-laneParams.bottomMargin
        val showArtist=artist.text.isNotBlank() && metadataSpace>=title.lineHeight+dp(3)+artist.lineHeight
        show(artist,showArtist)
        show(nextSlot,next.visibility==VISIBLE && metadataSpace>=title.lineHeight+(if(showArtist) dp(3)+artist.lineHeight else 0)+dp(2)+next.lineHeight)
        // Keep 16dp of visible wave after its two 6dp margins.
        val size=minOf(dp(if(roomy) 124 else 112),(topSpace-if(wave.visibility==VISIBLE) dp(28) else 0).coerceAtLeast(1))
        if(album.layoutParams.width!=size || album.layoutParams.height!=size) {
            album.layoutParams=album.layoutParams.apply { width=size; height=size }; changed=true
        }
        if(changed) super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }

    private fun dp(value: Int)=(value*resources.displayMetrics.density+.5f).toInt()
}
