package com.ruben.launcherruby.ui.home.music

import kotlin.math.roundToInt

internal data class SpotifyPopupRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
internal enum class SpotifyPopupDirection { LEFT, BELOW, COLUMN }
internal data class SpotifyPopupBounds(val x: Int, val y: Int, val width: Int, val height: Int, val visibleRowCount: Int,
    val compact: Boolean = false)
internal object SpotifyPopupGeometry {
    fun calculate(anchor: SpotifyPopupRect, viewport: SpotifyPopupRect, direction: SpotifyPopupDirection, density: Float,
        tab: SpotifyLibraryTab = SpotifyLibraryTab.PLAYLISTS, detail: Boolean = false): SpotifyPopupBounds? {
        if (!density.isFinite() || density <= 0) return null
        fun dp(value: Int) = (value * density).roundToInt()
        val margin=dp(16); val gap=dp(8)
        val left=viewport.left+margin; val right=viewport.right-margin
        val top=viewport.top+margin; val bottom=viewport.bottom-margin
        val availableWidth=if(direction==SpotifyPopupDirection.LEFT) minOf(anchor.left-gap,right)-left else right-left
        val availableHeight=if(direction==SpotifyPopupDirection.BELOW) bottom-maxOf(anchor.bottom+gap,top) else bottom-top
        val queue=tab==SpotifyLibraryTab.QUEUE
        val width=minOf(dp(if(queue) 400 else 440),availableWidth)
        val compact=availableHeight<dp(480)
        // Reserve the measured headers, two-line status and 60dp recovery actions before counting full rows.
        val fixed=dp(if(queue) { if(compact) 240 else 286 } else if(detail) { if(compact) 240 else 258 } else if(compact) 176 else 196)
        val row=dp(64)
        val minimumWidth = if (direction == SpotifyPopupDirection.COLUMN) 208 else if (queue) 312 else 280
        if(width<dp(minimumWidth) || row<=0) return null
        val maxRows=if(queue) { if(compact) 3 else 4 } else 6
        val rows=((availableHeight-fixed)/row).coerceAtMost(maxRows)
        if(rows<1) return null
        // Leave a scroll hint when the viewport cannot fit a second full row.
        val height=minOf(availableHeight,fixed+maxOf(2,rows)*row)
        val x=if(direction==SpotifyPopupDirection.LEFT) minOf(anchor.left-gap,right)-width else (anchor.right-width).coerceIn(left,right-width)
        val y=if(direction==SpotifyPopupDirection.BELOW) maxOf(anchor.bottom+gap,top) else anchor.top.coerceIn(top,bottom-height)
        return SpotifyPopupBounds(x,y,width,height,rows,compact)
    }
}
