package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.*
import org.junit.Test

class SpotifyPopupGeometryTest {
    @Test fun cardOpensLeftAndClassicBelowWithoutLeavingViewport() {
        val viewport=SpotifyPopupRect(0,0,1280,720); val anchor=SpotifyPopupRect(1052,84,1100,132)
        val left=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.LEFT,1f)!!
        assertEquals(684,left.x); assertEquals(360,left.width); assertEquals(5,left.visibleRowCount)
        assertTrue(left.x+left.width<anchor.left); assertTrue(left.y+left.height<=704)
        val below=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f)!!
        assertEquals(740,below.x); assertEquals(140,below.y); assertEquals(5,below.visibleRowCount); assertTrue(below.x+below.width<=1264)
    }
    @Test fun smallViewportKeepsTouchTargetsAndRefusesImpossiblePlacement() {
        val viewport=SpotifyPopupRect(0,0,800,480); val anchor=SpotifyPopupRect(700,40,748,88)
        val bounds=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f)!!
        assertEquals(2,bounds.visibleRowCount); assertEquals(336,bounds.height)
        assertNull(SpotifyPopupGeometry.calculate(SpotifyPopupRect(0,0,48,48),viewport,SpotifyPopupDirection.LEFT,1f))
        assertNull(SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,2f))
    }
}
