package com.ruben.launcherruby.ui.home.music

import java.io.ByteArrayInputStream
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import com.ruben.launcherruby.ui.home.HomeViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropLayoutContractTest {
    private val classicLayout = File("src/main/res/layout/activity_home.xml").readText()
    private val cardLayout = File("src/main/res/layout/activity_home_card.xml").readText()
    private val performanceLayout = File("src/main/res/layout/activity_home_performance.xml").readText()
    private val homeViews = HomeViews()
    private val classicController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt"
    ).readText()
    private val cardController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCardDashboardController.kt"
    ).readText()
    private val performanceController = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomePerformanceDashboardController.kt").readText()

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
    fun performanceBackdropAndGradientAreClippedChildrenOfTheCruiseStrip() {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = false }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(performanceLayout.toByteArray(Charsets.UTF_8)))
        val cruise = findElementById(document.documentElement, "cruiseMusicStripPerf")
        val backdrop = findElementById(document.documentElement, "musicAlbumBackdropPerf")
        val gradient = findElementById(document.documentElement, "musicAnimatedBackgroundPerf")
        val albumCard = findElementById(document.documentElement, "cardAlbumCruise")
        val album = findElementById(document.documentElement, "albumArtCruise")
        assertNotNull(cruise)
        assertNotNull(backdrop)
        assertNotNull(gradient)
        assertNotNull(albumCard)
        assertNotNull(album)
        assertSame(cruise, backdrop!!.parentNode)
        assertSame(cruise, gradient!!.parentNode)
        assertSame(cruise, albumCard!!.parentNode)
        assertSame(albumCard, album!!.parentNode)
        val children = (0 until cruise!!.childNodes.length)
            .map { cruise.childNodes.item(it) }
            .filter { it.nodeType == Node.ELEMENT_NODE }
        assertTrue(children.indexOf(backdrop) < children.indexOf(gradient))
        assertTrue(children.indexOf(gradient) < children.indexOf(albumCard))
        val host = openingTag(performanceLayout, "cruiseMusicStripPerf")
        assertTrue(host.contains("android:clipChildren=\"true\""))
        assertTrue(host.contains("android:clipToOutline=\"true\""))
        assertTrue(openingTag(performanceLayout, "musicAlbumBackdropPerf")
            .contains("android:importantForAccessibility=\"no\""))
        assertTrue(openingTag(performanceLayout, "musicAnimatedBackgroundPerf")
            .contains("android:importantForAccessibility=\"no\""))
    }

    @Test
    fun dashboardBindingsKeepPerformanceGlobalAndMusicGradientsDistinct() {
        assertNull(homeViews.musicAlbumBackdrop)
        assertTrue(classicController.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdrop"))
        assertTrue(cardController.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdrop"))
        assertTrue(performanceController.contains("views.musicAlbumBackdrop = binding.musicAlbumBackdropPerf"))
        assertTrue(performanceController.contains("views.musicBackdropHost = binding.cruiseMusicStripPerf"))
        assertTrue(performanceController.contains("views.animatedBackground = binding.animatedBackground"))
        assertTrue(performanceController.contains("views.musicAnimatedBackground = binding.musicAnimatedBackgroundPerf"))
    }

    @Test
    fun strengthenedGuardsRejectTheirMutations() {
        assertThrows(AssertionError::class.java) {
            assertBackdropIsImmediatelyFollowedByAnimatedBackground(
                """
                <root xmlns:android="http://schemas.android.com/apk/res/android">
                <ImageView android:id="@+id/musicAlbumBackdrop" />
                <!-- <com.ruben.launcherruby.ui.views.AnimatedGradientView
                    android:id="@+id/musicAnimatedBackground" /> -->
                <View android:id="@+id/unrelatedSibling" />
                <com.ruben.launcherruby.ui.views.AnimatedGradientView
                    android:id="@+id/musicAnimatedBackground" />
                </root>
                """.trimIndent()
            )
        }
        assertThrows(AssertionError::class.java) {
            assertBackdropIsImmediatelyFollowedByAnimatedBackground(
                """
                <root xmlns:android="http://schemas.android.com/apk/res/android">
                <ImageView android:id="@+id/musicAlbumBackdrop" />
                <View android:id="@+id/unrelatedSibling" />
                <com.ruben.launcherruby.ui.views.AnimatedGradientView
                    android:id="@+id/musicAnimatedBackground" />
                </root>
                """.trimIndent()
            )
        }
    }

    private fun sanitizeKotlinSource(source: String): String {
        val sanitized = StringBuilder(source.length)
        var index = 0
        while (index < source.length) {
            val end = when {
                source.startsWith("//", index) -> source.indexOf('\n', index).takeUnless { it < 0 } ?: source.length
                source.startsWith("/*", index) -> skipBlockComment(source, index)
                source.startsWith("\"\"\"", index) -> source.indexOf("\"\"\"", index + 3)
                    .takeUnless { it < 0 }?.plus(3) ?: source.length
                source[index] == '"' -> skipQuoted(source, index, '"')
                source[index] == '\'' -> skipQuoted(source, index, '\'')
                else -> {
                    sanitized.append(source[index])
                    index++
                    continue
                }
            }
            appendBlankPreservingLines(source, index, end, sanitized)
            index = end
        }
        return sanitized.toString()
    }

    private fun skipBlockComment(source: String, start: Int): Int {
        var depth = 1
        var index = start + 2
        while (index < source.length) {
            when {
                source.startsWith("/*", index) -> {
                    depth++
                    index += 2
                }
                source.startsWith("*/", index) -> {
                    depth--
                    index += 2
                    if (depth == 0) return index
                }
                else -> index++
            }
        }
        return source.length
    }

    private fun appendBlankPreservingLines(source: String, start: Int, end: Int, output: StringBuilder) {
        for (index in start until end) output.append(if (source[index] == '\n') '\n' else ' ')
    }

    private fun skipQuoted(source: String, start: Int, delimiter: Char): Int {
        var index = start + 1
        while (index < source.length) {
            if (source[index] == '\\') index += 2
            else if (source[index] == delimiter) return index + 1
            else index++
        }
        return source.length
    }

    private fun assertBackdropIsImmediatelyFollowedByAnimatedBackground(layout: String) {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = false }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(layout.toByteArray(Charsets.UTF_8)))
        val backdrop = findElementById(document.documentElement, "musicAlbumBackdrop")
        requireNotNull(backdrop) { "Missing view musicAlbumBackdrop" }
        val siblings = (0 until backdrop.parentNode.childNodes.length)
            .map { backdrop.parentNode.childNodes.item(it) }
            .filter { it.nodeType == Node.ELEMENT_NODE }
        val backdropIndex = siblings.indexOf(backdrop)
        assertTrue(backdropIndex >= 0 && backdropIndex + 1 < siblings.size)
        val nextSibling = siblings[backdropIndex + 1] as Element
        assertEquals(
            "com.ruben.launcherruby.ui.views.AnimatedGradientView",
            nextSibling.tagName
        )
        assertEquals("@+id/musicAnimatedBackground", nextSibling.getAttribute("android:id"))
    }

    private fun findElementById(element: Element, id: String): Element? {
        if (element.getAttribute("android:id") == "@+id/$id") return element
        for (index in 0 until element.childNodes.length) {
            val child = element.childNodes.item(index)
            if (child.nodeType == Node.ELEMENT_NODE) {
                findElementById(child as Element, id)?.let { return it }
            }
        }
        return null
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
