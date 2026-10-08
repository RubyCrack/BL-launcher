package com.ruben.launcherruby.ui.home.music

import kotlin.math.roundToInt

internal data class SpotifyPopupRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
internal enum class SpotifyPopupDirection { LEFT, BELOW }
internal data class SpotifyPopupBounds(val x: Int, val y: Int, val width: Int, val height: Int, val visibleRowCount: Int,
    val compact: Boolean = false)
internal object SpotifyPopupGeometry {
    fun calculate(anchor: SpotifyPopupRect, viewport: SpotifyPopupRect, direction: SpotifyPopupDirection, density: Float,
        tab: SpotifyLibraryTab = SpotifyLibraryTab.PLAYLISTS): SpotifyPopupBounds? {
        if (!density.isFinite() || density <= 0) return null
        fun dp(value: Int) = (value * density).roundToInt()
        val margin=dp(16); val gap=dp(8)
        val left=viewport.left+margin; val right=viewport.right-margin
        val top=viewport.top+margin; val bottom=viewport.bottom-margin
        val availableWidth=if(direction==SpotifyPopupDirection.LEFT) minOf(anchor.left-gap,right)-left else right-left
        val queue=tab==SpotifyLibraryTab.QUEUE
        val width=minOf(dp(if(queue) 400 else 440),availableWidth)
        // Below never silently flips above, and left never silently becomes below.
        val availableHeight=if(direction==SpotifyPopupDirection.BELOW) bottom-maxOf(anchor.bottom+gap,top) else bottom-top
        val compact=availableHeight<dp(if(queue) 376 else 416)
        val row=dp(if(queue) 56 else if(compact) 92 else 112)
        // Navigation and actions keep 48dp targets; small playlists collapse only the count.
        val fixed=dp(if(compact) { if(queue) 180 else 120 } else { if(queue) 208 else 192 })
        val maxRows=if(queue && availableHeight>=dp(480)) 4 else 3
        val rows=((availableHeight-fixed)/row).coerceAtMost(maxRows)
        if (width < dp(312) || rows<2) return null
        val height=fixed+rows*row
        val x=if(direction==SpotifyPopupDirection.LEFT) minOf(anchor.left-gap,right)-width else (anchor.right-width).coerceIn(left,right-width)
        val y=if(direction==SpotifyPopupDirection.BELOW) maxOf(anchor.bottom+gap,top) else anchor.top.coerceIn(top,bottom-height)
        return SpotifyPopupBounds(x,y,width,height,rows,compact)
    }
}
