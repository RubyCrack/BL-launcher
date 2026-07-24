package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun homeConsumesTheImmutableArtworkPublicationInsteadOfTheBitmapFlow() {
        val homeActivity = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
        ).readText()

        assertTrue(homeActivity.contains("musicManager.artworkPublicationFlow.collectLatest"))
        assertFalse(homeActivity.contains("musicManager.caratulaFlow.collectLatest"))
    }

    @Test
    fun albumArtControllerOwnsRadioIconRendering() {
        val homeActivity = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
        ).readText()
        val controller = File(
            "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt"
        ).readText()

        assertFalse(homeActivity.contains("mostrarIconoRadioEnCaratula"))
        assertFalse(controller.contains("onShowRadioIcon"))
        assertTrue(controller.contains("AppIconCache.load(appContext"))
    }

    @Test
    fun trimMemoryCancelsAndReleasesSnapshotJobsWithoutRecyclingViewBitmaps() {
        val controller = File(
            "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt"
        ).readText()
        val trimMemory = controller.substringAfter("fun onTrimMemory()")
            .substringBefore("// ── Lógica interna")

        assertTrue(trimMemory.contains("albumSnapshotReadJob?.cancel()"))
        assertTrue(trimMemory.contains("albumSnapshotWriteJob?.cancel()"))
        assertTrue(trimMemory.contains("albumSnapshotReadJob = null"))
        assertTrue(trimMemory.contains("albumSnapshotWriteJob = null"))
        assertFalse(trimMemory.contains(".recycle()"))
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
