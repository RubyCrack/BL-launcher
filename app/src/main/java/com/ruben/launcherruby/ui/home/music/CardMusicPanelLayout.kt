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
    private lateinit var play: View

    override fun onFinishInflate() {
        super.onFinishInflate()
        content = findViewById(R.id.cardMusicContent)
        title = findViewById(R.id.txtSongName)
        artist = findViewById(R.id.txtArtistAndAlbum)
        next = findViewById(R.id.txtNextTrack)
        nextSlot = findViewById(R.id.cardNextTrackSlot)
        play = findViewById(R.id.btnPlayPause)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (!::content.isInitialized || content.measuredHeight <= 0) return
        var changed = false
        val hasNext = next.visibility == View.VISIBLE
        val nextHeight = if (hasNext) next.lineHeight + dp(10) else 0
        val base = artist.lineHeight + dp(6)
        // Keep the artwork/current track dominant on short screens; the full queue remains accessible.
        val showNext = hasNext && content.measuredHeight >= maxOf(dp(96), title.lineHeight * 2 + base) + nextHeight
        val rowHeight = content.measuredHeight - if (showNext) nextHeight else 0
        val artistVisibility = if (rowHeight >= title.lineHeight + base) View.VISIBLE else View.GONE
        if (artist.visibility != artistVisibility) { artist.visibility = artistVisibility; changed = true }
        val lines = if (rowHeight >= title.lineHeight * 2 + (if (artistVisibility == View.VISIBLE) base else 0)) 2 else 1
        if (title.maxLines != lines) { title.maxLines = lines; changed = true }
        val visibility = if (showNext) View.VISIBLE else View.GONE
        if (nextSlot.visibility != visibility) { nextSlot.visibility = visibility; changed = true }
        val target = dp(if (measuredWidth - paddingLeft - paddingRight < dp(264)) 48 else 56)
        if (play.layoutParams.width != target || play.layoutParams.height != target) {
            play.layoutParams = play.layoutParams.apply { width = target; height = target }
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

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
}
