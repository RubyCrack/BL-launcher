package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeMiniEqualizerContractTest {

    @Test
    fun classicDashboardUsesMiniEqualizerViewForMusicSourceSelector() {
        val layout = File("src/main/res/layout/activity_home.xml").readText()
        assertTrue(
            "activity_home.xml should use MiniEqualizerView for btnSelectorMusica",
            layout.contains("<com.ruben.launcherruby.ui.views.MiniEqualizerView")
        )
        assertTrue(
            "btnSelectorMusica ID must exist on MiniEqualizerView",
            layout.contains("android:id=\"@+id/btnSelectorMusica\"")
        )
    }

    @Test
    fun miniEqualizerViewExtendsAppCompatImageButton() {
        val viewSource = File("src/main/java/com/ruben/launcherruby/ui/views/MiniEqualizerView.kt").readText()
        assertTrue(
            "MiniEqualizerView must extend AppCompatImageButton for tint and click compatibility",
            viewSource.contains(": AppCompatImageButton(")
        )
        assertTrue(
            "MiniEqualizerView must support setPlaying",
            viewSource.contains("fun setPlaying(playing: Boolean)")
        )
        assertTrue(
            "updatePaintColor must guard against uninitialized barPaint during super init",
            viewSource.contains("val paint = barPaint ?: return")
        )
    }
}
