package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropLayoutContractTest {
    private val classicLayout = File("src/main/res/layout/activity_home.xml").readText()
    private val cardLayout = File("src/main/res/layout/activity_home_card.xml").readText()
    private val performanceLayout = File("src/main/res/layout/activity_home_performance.xml").readText()
    private val views = File("src/main/java/com/ruben/launcherruby/ui/home/HomeViews.kt").readText()
    private val classicController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt"
    ).readText()
    private val cardController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCardDashboardController.kt"
    ).readText()
    private val activity = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()

    @Test
    fun classicAndCardExposeOneBackdropBeforeAnimatedBackground() {
        listOf(classicLayout, cardLayout).forEach { layout ->
            assertEquals(1, layout.countMatches("android:id=\"@+id/musicAlbumBackdrop\""))
            val backdrop = openingTag(layout, "musicAlbumBackdrop")
            assertTrue(backdrop.contains("android:layout_width=\"match_parent\""))
            assertTrue(backdrop.contains("android:layout_height=\"match_parent\""))
            assertTrue(backdrop.contains("android:scaleType=\"centerCrop\""))
            assertTrue(backdrop.contains("android:visibility=\"gone\""))
            assertTrue(backdrop.contains("android:importantForAccessibility=\"no\""))
            assertTrue(
                layout.indexOf("musicAlbumBackdrop") <
                    layout.indexOf("musicAnimatedBackground")
            )
        }
    }

    @Test
    fun performanceDoesNotExposeBackdrop() {
        assertTrue(!performanceLayout.contains("musicAlbumBackdrop"))
    }

    @Test
    fun backdropIsNullableAndBoundOnlyByClassicAndCard() {
        assertTrue(views.contains("var musicAlbumBackdrop:"))
        assertTrue(views.contains("ImageView? = null"))
        assertTrue(classicController.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdrop"))
        assertTrue(cardController.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdrop"))
        assertTrue(activity.contains("views.musicAlbumBackdrop = null"))
    }

    private fun openingTag(layout: String, id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        val start = layout.lastIndexOf('<', markerIndex)
        val end = layout.indexOf('>', markerIndex)
        return layout.substring(start, end + 1)
    }

    private fun String.countMatches(value: String): Int = windowed(value.length).count { it == value }
}
