package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.ruben.launcherruby.R

/** Fits the Card's secondary metadata to its measured viewport, with no timers or listeners. */
class CardMusicPanelLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : ConstraintLayout(context, attrs, defStyleAttr) {
    private lateinit var content: View
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var next: TextView
    private lateinit var nextSlot: View
    private lateinit var album: View
    private lateinit var play: View
    private lateinit var controls: View
    private lateinit var appIcon: View
    private lateinit var playlists: View
    private lateinit var selector: View

    override fun onFinishInflate() {
        super.onFinishInflate()
        content = findViewById(R.id.cardMusicContent)
        title = findViewById(R.id.txtSongName)
        artist = findViewById(R.id.txtArtistAndAlbum)
        next = findViewById(R.id.txtNextTrack)
        nextSlot = findViewById(R.id.cardNextTrackSlot)
        album = findViewById(R.id.cardAlbum)
        play = findViewById(R.id.btnPlayPause)
        controls=findViewById(R.id.controlsLayout)
        appIcon=findViewById(R.id.imgAppActual); playlists=findViewById(R.id.btnSpotifyPlaylists)
        selector=findViewById(R.id.btnSelectorMusica)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (::play.isInitialized) {
            val target=dp(if(MeasureSpec.getSize(widthMeasureSpec)-paddingLeft-paddingRight<dp(264)) 48 else 64)
            resize(play,target,true)
            resize(controls,if(play.visibility==GONE) dp(64) else maxOf(dp(56),target),false)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (!::content.isInitialized || content.measuredHeight <= 0) return
        var changed = false
        val hasNext = next.visibility == View.VISIBLE
        val nextHeight = if (hasNext) next.lineHeight + dp(10) else 0
        val hasArtist = artist.text.isNotBlank()
        val base = if (hasArtist) artist.lineHeight + dp(6) else 0
        val gap = dp(4)
        val available = content.measuredHeight
        val showNext = hasNext && available >= dp(64) + title.lineHeight + base + gap + nextHeight
        val remaining = available - if (showNext) nextHeight else 0
        val showArtist = hasArtist && remaining >= dp(48) + title.lineHeight + base + gap
        val lines = 1
        val artistVisibility = if (showArtist) View.VISIBLE else View.GONE
        if (artist.visibility != artistVisibility) { artist.visibility = artistVisibility; changed = true }
        if (title.maxLines != lines) { title.maxLines = lines; changed = true }
        val visibility = if (showNext) View.VISIBLE else View.GONE
        if (nextSlot.visibility != visibility) { nextSlot.visibility = visibility; changed = true }
        val coverSpace = (remaining - title.lineHeight * lines - (if (showArtist) base else 0) - gap).coerceAtLeast(1)
        // Share the header row while keeping artwork outside the real action hit targets.
        val leftActions=appIcon.measuredWidth+if(playlists.visibility==VISIBLE) playlists.measuredWidth+dp(8) else 0
        val coverWidth=(content.measuredWidth-2*(maxOf(leftActions,selector.measuredWidth)+dp(8))).coerceAtLeast(1)
        val coverSize = minOf(coverWidth, coverSpace)
        if (album.layoutParams.width != coverSize || album.layoutParams.height != coverSize) {
            album.layoutParams = album.layoutParams.apply { width = coverSize; height = coverSize }
            changed = true
        }
        // Only a viewport/state transition needs a second measure; steady progress ticks do not.
        if (changed) {
            // The nested row may have measured its text before the next-track lane collapsed.
            title.forceLayout(); artist.forceLayout(); (title.parent as View).forceLayout()
            content.requestLayout()
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun resize(view: View, size: Int, widthToo: Boolean) {
        if(view.layoutParams.height!=size || (widthToo && view.layoutParams.width!=size))
            view.layoutParams=view.layoutParams.apply { height=size; if(widthToo) width=size }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
}
