package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.util.AttributeSet
import android.view.View
import com.google.android.material.card.MaterialCardView

/** Reports ancestor and window visibility without observing every window draw. */
class AlbumArtCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialCardViewStyle
) : MaterialCardView(context, attrs, defStyleAttr) {
    internal var onRenderingVisibilityChanged: ((Boolean) -> Unit)? = null

    private fun notifyVisibility() {
        onRenderingVisibilityChanged?.invoke(
            isAttachedToWindow && windowVisibility == VISIBLE && isShown
        )
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        notifyVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        notifyVisibility()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        notifyVisibility()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        onRenderingVisibilityChanged?.invoke(false)
    }
}
