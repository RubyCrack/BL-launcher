package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.util.AttributeSet
import android.view.View
import com.google.android.material.card.MaterialCardView

/** Owns artwork clipping and reports visibility without observing every window draw. */
class AlbumArtCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialCardViewStyle
) : MaterialCardView(context, attrs, defStyleAttr) {
    internal var onRenderingVisibilityChanged: ((Boolean) -> Unit)? = null
    internal var isRenderingVisible = false
        private set

    private var circular = false
    private var rectangularRadius = 0f

    internal fun setVinylShape(enabled: Boolean) {
        if (circular == enabled) return
        if (enabled) rectangularRadius = radius
        circular = enabled
        radius = if (enabled) minOf(width, height) / 2f else rectangularRadius
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (circular) radius = minOf(w, h) / 2f
    }

    private fun updateRenderingVisibility(visible: Boolean) {
        if (isRenderingVisible == visible) return
        isRenderingVisible = visible
        onRenderingVisibilityChanged?.invoke(visible)
    }

    private fun refreshRenderingVisibility(windowVisibility: Int = this.windowVisibility) {
        updateRenderingVisibility(isAttachedToWindow && windowVisibility == VISIBLE && isShown)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        refreshRenderingVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        refreshRenderingVisibility(visibility)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshRenderingVisibility()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        updateRenderingVisibility(false)
    }
}
