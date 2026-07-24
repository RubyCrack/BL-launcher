package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class HomeAlbumArtLayoutContractTest {
    @Test
    fun primaryAlbumArtViewsDoNotDeclareTheMusicNotePlaceholder() {
        listOf(
            "src/main/res/layout/activity_home.xml",
            "src/main/res/layout/activity_home_card.xml"
        ).forEach { path ->
            assertFalse(
                "$path imgAlbum declares the music-note placeholder",
                openingTag(File(path).readText(), "imgAlbum")
                    .contains("android:src=\"@drawable/ic_music_note\"")
            )
        }
    }

    @Test
    fun albumArtCollectorDoesNotWriteThroughCruisePanel() {
        val homeActivity = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
        ).readText()

        assertFalse(
            "Home artwork collector delegates to a second writer",
            homeActivity.contains("cruisePanel?.onAlbumArt(bitmap)")
        )
    }

    private fun openingTag(layout: String, id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        val start = layout.lastIndexOf('<', markerIndex)
        val end = layout.indexOf('>', markerIndex)
        return layout.substring(start, end + 1)
    }
}
