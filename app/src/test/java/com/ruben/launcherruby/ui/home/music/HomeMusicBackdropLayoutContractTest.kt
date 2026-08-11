package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
            assertBackdropIsImmediatelyFollowedByAnimatedBackground(layout)
        }
    }

    @Test
    fun performanceDoesNotExposeBackdrop() {
        assertTrue(!performanceLayout.contains("musicAlbumBackdrop"))
    }

    @Test
    fun backdropIsNullableAndBoundOnlyByClassicAndCard() {
        assertExactNullableDeclaration(views)
        assertTrue(classicController.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdrop"))
        assertTrue(cardController.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdrop"))
        assertPerformanceBackdropIsCleared(activity)
    }

    @Test
    fun strengthenedGuardsRejectTheirMutations() {
        assertThrows(AssertionError::class.java) {
            assertExactNullableDeclaration("var musicAlbumBackdrop: ImageView? = ImageView()")
        }
        assertThrows(AssertionError::class.java) {
            assertPerformanceBackdropIsCleared(
                "is Binding.Performance -> { views.musicAlbumBackdrop = binding.musicAlbumBackdrop }"
            )
        }
        assertThrows(AssertionError::class.java) {
            assertBackdropIsImmediatelyFollowedByAnimatedBackground(
                """
                <ImageView android:id="@+id/musicAlbumBackdrop" />
                <View android:id="@+id/unrelatedSibling" />
                <com.ruben.launcherruby.ui.views.AnimatedGradientView
                    android:id="@+id/musicAnimatedBackground" />
                """.trimIndent()
            )
        }
    }

    private fun assertExactNullableDeclaration(source: String) {
        val normalized = source.replace(Regex("\\s+"), " ").trim()
        assertTrue(normalized.contains("var musicAlbumBackdrop: ImageView? = null"))
    }

    private fun assertPerformanceBackdropIsCleared(source: String) {
        val performanceBody = extractKotlinBlock(source, "is Binding.Performance -> {")
        assertTrue(performanceBody.contains("views.musicAlbumBackdrop = null"))
    }

    private fun assertBackdropIsImmediatelyFollowedByAnimatedBackground(layout: String) {
        val backdropEnd = layout.indexOf('>', layout.indexOf("@+id/musicAlbumBackdrop"))
        require(backdropEnd >= 0) { "Missing backdrop closing tag" }
        val remainder = layout.substring(backdropEnd + 1)
            .replace(Regex("(?s)<!--.*?-->"), "")
            .trimStart()
        val nextTagEnd = remainder.indexOf('>')
        require(nextTagEnd >= 0) { "Missing sibling after backdrop" }
        val nextTag = remainder.substring(0, nextTagEnd + 1)
        assertTrue(nextTag.startsWith("<com.ruben.launcherruby.ui.views.AnimatedGradientView"))
        assertTrue(nextTag.contains("android:id=\"@+id/musicAnimatedBackground\""))
    }

    private fun extractKotlinBlock(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        require(markerIndex >= 0) { "Missing Kotlin block $marker" }
        val openingBrace = source.indexOf('{', markerIndex + marker.length - 1)
        var depth = 0
        var index = openingBrace
        while (index < source.length) {
            when {
                source.startsWith("//", index) -> {
                    index = source.indexOf('\n', index).takeUnless { it < 0 } ?: source.length
                }
                source.startsWith("/*", index) -> {
                    index = source.indexOf("*/", index + 2).takeUnless { it < 0 }?.plus(2) ?: source.length
                }
                source[index] == '"' -> index = skipString(source, index, '"')
                source[index] == '\'' -> index = skipString(source, index, '\'')
                source[index] == '{' -> {
                    depth++
                    index++
                }
                source[index] == '}' -> {
                    depth--
                    index++
                    if (depth == 0) return source.substring(openingBrace + 1, index - 1)
                }
                else -> index++
            }
        }
        error("Unclosed Kotlin block $marker")
    }

    private fun skipString(source: String, start: Int, delimiter: Char): Int {
        var index = start + 1
        while (index < source.length) {
            if (source[index] == '\\') {
                index += 2
            } else if (source[index] == delimiter) {
                return index + 1
            } else {
                index++
            }
        }
        return source.length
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
