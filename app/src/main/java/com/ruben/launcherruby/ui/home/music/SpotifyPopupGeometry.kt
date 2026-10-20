package com.ruben.launcherruby.ui.home.music

import kotlin.math.roundToInt

internal data class SpotifyPopupRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
internal enum class SpotifyPopupDirection { LEFT, BELOW }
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
        var width=minOf(dp(if(queue) 400 else 440),availableWidth)
        val compact=availableHeight<dp(480)
        val fixed=dp(if(queue) { if(compact) 224 else 266 } else if(detail) { if(compact) 220 else 246 } else if(compact) 156 else 176)
        // Keep two usable columns; the shortest viewport may need scrolling to reveal the card footer.
        if(!queue && !detail) width=minOf(width,maxOf(dp(280),2*(availableHeight-fixed-dp(30))))
        val row=if(queue || detail) dp(64) else width/2+dp(30)
        if(width<dp(if(queue) 312 else 280) || row<=0) return null
        val maxRows=if(queue && availableHeight>=dp(480)) 4 else if(detail) 6 else if(queue) 3 else 2
        val rows=((availableHeight-fixed)/row).coerceAtMost(maxRows)
        if(rows<1 && (queue || detail || availableHeight-fixed<dp(96))) return null
        // Keep the remaining space as a scroll hint when two full 64dp rows cannot fit.
        val height=minOf(availableHeight,fixed+maxOf(if(queue || detail) 2 else 1,rows)*row)
        val x=if(direction==SpotifyPopupDirection.LEFT) minOf(anchor.left-gap,right)-width else (anchor.right-width).coerceIn(left,right-width)
        val y=if(direction==SpotifyPopupDirection.BELOW) maxOf(anchor.bottom+gap,top) else anchor.top.coerceIn(top,bottom-height)
        return SpotifyPopupBounds(x,y,width,height,rows,compact)
    }
}
