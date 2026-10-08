package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.*
import org.junit.Test

class SpotifyPopupGeometryTest {
    @Test fun cardOpensLeftAndClassicBelowWithoutLeavingViewport() {
        val viewport=SpotifyPopupRect(0,0,1280,720); val anchor=SpotifyPopupRect(1052,84,1100,132)
        val left=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.LEFT,1f)!!
        assertEquals(604,left.x); assertEquals(440,left.width); assertEquals(3,left.visibleRowCount)
        assertTrue(left.x+left.width<anchor.left); assertTrue(left.y+left.height<=704)
        val below=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f)!!
        assertEquals(660,below.x); assertEquals(140,below.y); assertEquals(3,below.visibleRowCount); assertTrue(below.x+below.width<=1264)
    }
    @Test fun smallViewportKeepsTouchTargetsAndRefusesImpossiblePlacement() {
        val viewport=SpotifyPopupRect(0,0,800,480); val anchor=SpotifyPopupRect(700,40,748,88)
        val bounds=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f)!!
        assertEquals(2,bounds.visibleRowCount); assertEquals(368,bounds.height)
        assertNull(SpotifyPopupGeometry.calculate(SpotifyPopupRect(0,0,48,48),viewport,SpotifyPopupDirection.LEFT,1f))
        assertNull(SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,2f))
    }
    @Test fun compactClassicKeepsFourFoldersBelowItsActualSmallScreenAnchor() {
        val bounds=SpotifyPopupGeometry.calculate(SpotifyPopupRect(320,102,368,150),SpotifyPopupRect(0,0,800,480),
            SpotifyPopupDirection.BELOW,1f)
        assertNotNull(bounds)
        assertEquals(2,bounds!!.visibleRowCount); assertEquals(300,bounds.height)
        assertEquals(158,bounds.y); assertTrue(bounds.y+bounds.height<=464)
    }
    @Test fun queueIsSmallerThanFoldersAndKeepsTheSameDirection() {
        val anchor=SpotifyPopupRect(1052,84,1100,132); val viewport=SpotifyPopupRect(0,0,1280,720)
        val folders=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.LEFT,1f)!!
        val queue=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.LEFT,1f,SpotifyLibraryTab.QUEUE)!!
        assertEquals(400,queue.width); assertEquals(368,queue.height); assertEquals(4,queue.visibleRowCount)
        assertTrue(queue.width<folders.width); assertTrue(queue.height<folders.height)
        assertTrue(queue.x+queue.width<anchor.left)
    }
    @Test fun smallClassicQueueFitsThreeReadableRowsBelowTheAnchor() {
        val queue=SpotifyPopupGeometry.calculate(SpotifyPopupRect(320,102,368,150),SpotifyPopupRect(0,0,800,480),
            SpotifyPopupDirection.BELOW,1f,SpotifyLibraryTab.QUEUE)!!
        assertEquals(3,queue.visibleRowCount); assertEquals(284,queue.height)
        assertEquals(158,queue.y); assertTrue(queue.y+queue.height<=464)
    }
    @Test fun mediumClassicQueueRemainsShorterThanTwoRowsOfFolders() {
        val anchor=SpotifyPopupRect(620,100,668,148); val viewport=SpotifyPopupRect(0,0,1024,600)
        val folders=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f)!!
        val queue=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f,SpotifyLibraryTab.QUEUE)!!
        assertEquals(368,folders.height); assertEquals(312,queue.height); assertEquals(3,queue.visibleRowCount)
        assertTrue(queue.height<folders.height); assertTrue(queue.width<folders.width)
    }
}
