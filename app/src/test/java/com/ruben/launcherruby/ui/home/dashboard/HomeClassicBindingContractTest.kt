package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeClassicBindingContractTest {
    private val layout = File("src/main/res/layout/activity_home.xml").readText()

    @Test
    fun classicKeepsCommonMusicAndPhoneBindingIds() {
        listOf(
            "imgAlbum",
            "txtSongName",
            "txtArtistAndAlbum",
            "txtNextTrack",
            "imgAppActual",
            "btnPrev",
            "btnPlayPause",
            "btnNext",
            "btnShuffle",
            "btnRepeat",
            "musicProgress",
            "musicProgressBlock",
            "musicProgressRing",
            "musicProgressTouch",
            "phoneWidget",
            "phoneAnimatedBackground",
            "txtThermalWarningGlobal",
        ).forEach { id ->
            assertTrue("Missing common binding $id", layout.contains("@+id/$id"))
        }
    }

    @Test
    fun classicIncludesItsDedicatedVerticalDock() {
        assertTrue(
            "Classic main layout must include its vertical dock",
            layout.contains("@layout/layout_classic_vertical_dock"),
        )
    }
}
