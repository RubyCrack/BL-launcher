package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeClassicBindingContractTest {
    private val layout = File("src/main/res/layout/activity_home.xml").readText()

    @Test
    fun classicKeepsCommonMusicBindingIds() {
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
            "txtThermalWarningGlobal",
        ).forEach { id ->
            assertTrue("Missing common binding $id", layout.contains("@+id/$id"))
        }
    }

    @Test
    fun classicKeepsPhoneBindingIdsInDeferredPanel() {
        assertTrue(layout.contains("android:layout=\"@layout/layout_classic_phone_widget\""))
        val phone = File("src/main/res/layout/layout_classic_phone_widget.xml").readText()
        listOf("phoneWidget", "phoneAnimatedBackground", "imgPhoneIcon",
            "txtPhoneStatus", "txtPhonePrimary", "txtPhoneSecondary").forEach { id ->
            assertTrue("Missing phone binding $id", phone.contains("@+id/$id"))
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
