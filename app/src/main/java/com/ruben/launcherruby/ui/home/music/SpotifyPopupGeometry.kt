package com.ruben.launcherruby.ui.home.music

import kotlin.math.roundToInt

internal data class SpotifyPopupRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
internal enum class SpotifyPopupDirection { LEFT, BELOW }
internal data class SpotifyPopupBounds(val x: Int, val y: Int, val width: Int, val height: Int, val visibleRowCount: Int)
internal object SpotifyPopupGeometry {
    fun calculate(anchor: SpotifyPopupRect, viewport: SpotifyPopupRect, direction: SpotifyPopupDirection, density: Float): SpotifyPopupBounds? {
        if (!density.isFinite() || density <= 0) return null
        fun dp(value: Int) = (value * density).roundToInt()
        val margin=dp(16); val gap=dp(8); val row=dp(64); val fixed=dp(208)
        val left=viewport.left+margin; val right=viewport.right-margin
        val top=viewport.top+margin; val bottom=viewport.bottom-margin
        val availableWidth=if(direction==SpotifyPopupDirection.LEFT) minOf(anchor.left-gap,right)-left else right-left
        val width=minOf(dp(360),availableWidth)
        // Below never silently flips above, and left never silently becomes below.
        val availableHeight=if(direction==SpotifyPopupDirection.BELOW) bottom-maxOf(anchor.bottom+gap,top) else bottom-top
        val rows=((availableHeight-fixed)/row).coerceAtMost(5)
        if (width < dp(200) || rows<1) return null
        val height=fixed+rows*row
        val x=if(direction==SpotifyPopupDirection.LEFT) minOf(anchor.left-gap,right)-width else (anchor.right-width).coerceIn(left,right-width)
        val y=if(direction==SpotifyPopupDirection.BELOW) maxOf(anchor.bottom+gap,top) else anchor.top.coerceIn(top,bottom-height)
        return SpotifyPopupBounds(x,y,width,height,rows)
    }
}
