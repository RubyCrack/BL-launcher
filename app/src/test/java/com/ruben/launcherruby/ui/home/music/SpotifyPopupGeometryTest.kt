package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.*
import org.junit.Test

class SpotifyPopupGeometryTest {
    @Test fun freeformColumnFitsQueueAndPlaylistDetailsWithoutCoveringMap() {
        val viewport = SpotifyPopupRect(675, 0, 1024, 600)
        val anchor = SpotifyPopupRect(710, 180, 758, 228)
        for ((tab, detail) in listOf(SpotifyLibraryTab.QUEUE to false, SpotifyLibraryTab.PLAYLISTS to true)) {
            val bounds = SpotifyPopupGeometry.calculate(anchor, viewport, SpotifyPopupDirection.COLUMN, 1f, tab, detail)!!
            assertTrue(bounds.x >= viewport.left)
            assertTrue(bounds.x + bounds.width <= viewport.right)
            assertTrue(bounds.visibleRowCount >= 2)
        }
    }
    @Test fun freeformColumnStillOpensOnAn800By480Display() {
        val viewport = SpotifyPopupRect(526, 0, 800, 480)
        val anchor = SpotifyPopupRect(550, 140, 598, 188)
        for ((tab, detail) in listOf(SpotifyLibraryTab.PLAYLISTS to false, SpotifyLibraryTab.QUEUE to false,
                SpotifyLibraryTab.PLAYLISTS to true)) {
            val bounds = SpotifyPopupGeometry.calculate(anchor, viewport, SpotifyPopupDirection.COLUMN, 1f, tab, detail)!!
            assertTrue(bounds.x >= viewport.left)
            assertTrue(bounds.x + bounds.width <= viewport.right)
            assertTrue(bounds.visibleRowCount >= 1)
        }
    }
    @Test fun cardOpensLeftAndClassicBelowWithoutLeavingViewport() {
        val viewport=SpotifyPopupRect(0,0,1280,720); val anchor=SpotifyPopupRect(1052,84,1100,132)
        val left=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.LEFT,1f)!!
        assertEquals(604,left.x); assertEquals(440,left.width); assertEquals(6,left.visibleRowCount)
        assertEquals(580,left.height)
        assertTrue(left.x+left.width<anchor.left); assertTrue(left.y+left.height<=704)
        val below=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f)!!
        assertEquals(660,below.x); assertEquals(140,below.y); assertEquals(5,below.visibleRowCount)
        assertEquals(516,below.height); assertTrue(below.x+below.width<=1264)
    }
    @Test fun shortViewportKeeps64dpRowsAndRefusesImpossiblePlacement() {
        val viewport=SpotifyPopupRect(0,0,800,480); val anchor=SpotifyPopupRect(700,40,748,88)
        val bounds=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f)!!
        assertEquals(3,bounds.visibleRowCount); assertEquals(368,bounds.height); assertEquals(440,bounds.width)
        assertNull(SpotifyPopupGeometry.calculate(SpotifyPopupRect(0,0,48,48),viewport,SpotifyPopupDirection.LEFT,1f))
        assertNull(SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,2f))
    }
    @Test fun compactClassicKeepsFullRowsAndRecoveryActions() {
        val bounds=SpotifyPopupGeometry.calculate(SpotifyPopupRect(320,102,368,150),SpotifyPopupRect(0,0,800,480),
            SpotifyPopupDirection.BELOW,1f)!!
        assertEquals(2,bounds.visibleRowCount); assertEquals(440,bounds.width); assertEquals(304,bounds.height)
        assertEquals(158,bounds.y); assertTrue(bounds.y+bounds.height<=464)
        assertTrue(bounds.height-176 >= 2*64)
    }
    @Test fun queueKeepsItsExistingFourReadableRowsAndDirection() {
        val anchor=SpotifyPopupRect(1052,84,1100,132); val viewport=SpotifyPopupRect(0,0,1280,720)
        val queue=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.LEFT,1f,SpotifyLibraryTab.QUEUE)!!
        assertEquals(400,queue.width); assertEquals(542,queue.height); assertEquals(4,queue.visibleRowCount)
        assertTrue(queue.x+queue.width<anchor.left); assertTrue(queue.y+queue.height<=704)
    }
    @Test fun smallClassicQueueFitsOneFull64dpRowAndAScrollHintBelowTheAnchor() {
        val queue=SpotifyPopupGeometry.calculate(SpotifyPopupRect(320,102,368,150),SpotifyPopupRect(0,0,800,480),
            SpotifyPopupDirection.BELOW,1f,SpotifyLibraryTab.QUEUE)!!
        assertEquals(1,queue.visibleRowCount); assertEquals(306,queue.height)
        assertTrue(queue.height-240 in 64 until 128)
        assertEquals(158,queue.y); assertTrue(queue.y+queue.height<=464)
    }
    @Test fun mediumClassicQueuePreservesTwoFullRowsAndRecoveryActions() {
        val anchor=SpotifyPopupRect(620,100,668,148); val viewport=SpotifyPopupRect(0,0,1024,600)
        val queue=SpotifyPopupGeometry.calculate(anchor,viewport,SpotifyPopupDirection.BELOW,1f,SpotifyLibraryTab.QUEUE)!!
        assertEquals(368,queue.height); assertEquals(2,queue.visibleRowCount)
        assertTrue(queue.x>=16); assertTrue(queue.y+queue.height<=584)
    }
    @Test fun compactDetailPreservesHeroAndOneFull64dpRowWithAScrollHint() {
        val bounds=SpotifyPopupGeometry.calculate(SpotifyPopupRect(320,102,368,150),SpotifyPopupRect(0,0,800,480),
            SpotifyPopupDirection.BELOW,1f,detail=true)!!
        assertEquals(1,bounds.visibleRowCount); assertEquals(306,bounds.height); assertEquals(440,bounds.width)
        assertTrue(bounds.height-240 in 64 until 128); assertTrue(bounds.y+bounds.height<=464)
    }
    @Test fun detailRefusesAViewportWithoutOneFullTrackRowAndNeverFlipsAbove() {
        assertNull(SpotifyPopupGeometry.calculate(SpotifyPopupRect(320,166,368,214),SpotifyPopupRect(0,0,800,480),
            SpotifyPopupDirection.BELOW,1f,detail=true))
    }
    @Test fun supportedHeadUnitsRetainFullRowsAndContextGap() {
        for ((width,height) in listOf(800 to 480,1024 to 600)) {
            val viewport=SpotifyPopupRect(0,0,width,height)
            val anchor=SpotifyPopupRect(width-160,102,width-112,150)
            for(direction in SpotifyPopupDirection.entries) {
                for(tab in SpotifyLibraryTab.entries) {
                    for(detail in listOf(false,true)) {
                        if(tab==SpotifyLibraryTab.QUEUE && detail) continue
                        val bounds=SpotifyPopupGeometry.calculate(anchor,viewport,direction,1f,tab,detail)!!
                        assertTrue(bounds.x>=16); assertTrue(bounds.x+bounds.width<=width-16)
                        assertTrue(bounds.y>=16); assertTrue(bounds.y+bounds.height<=height-16)
                        assertTrue(bounds.visibleRowCount>=1)
                        if(detail || tab==SpotifyLibraryTab.QUEUE) {
                            assertTrue(bounds.height>=64*bounds.visibleRowCount)
                            if(height>=600 || direction==SpotifyPopupDirection.LEFT) assertTrue(bounds.visibleRowCount>=2)
                        }
                    }
                }
            }
        }
    }
}
