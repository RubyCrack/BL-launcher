package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeClassicLayoutContractTest {
    private val layout = File("src/main/res/layout/activity_home.xml").readText()
    private val dock = File("src/main/res/layout/layout_classic_vertical_dock.xml")

    @Test
    fun classicUsesInstrumentGridWithoutMapSurface() {
        listOf(
            "classicMainSurface",
            "classicMusicCard",
            "classicSpeedometer",
            "classicSpeedThemeBackground",
            "classicVolumeSeek",
            "classicWeatherCard",
            "classicSafeRouteCard",
            "safeRouteViewClassic",
            "rowBluetooth",
            "rowWifi",
            "rowGps",
            "musicAnimatedBackground",
        ).forEach { id ->
            assertTrue("Missing $id", layout.contains("@+id/$id"))
        }

        listOf(
            "ViewStub",
            "MapView",
            "stub_map_content",
            "btnZoomIn",
            "btnZoomOut",
            "btnBuscar",
            "btnMiUbicacion",
            "txtMapTempCanbus",
            "txtMapTempValor",
        ).forEach { forbidden ->
            assertFalse("Classic still contains $forbidden", layout.contains(forbidden))
        }
    }

    @Test
    fun verticalDockUsesApprovedOrderAndTouchTargets() {
        assertTrue("Classic dock include is missing", dock.isFile)
        val dockLayout = dock.readText()
        val orderedIds = listOf(
            "btnNav",
            "btnMusic",
            "btnPhone",
            "btnWeb",
            "btnSettings",
            "btnHome",
            "btnProfile",
            "btnApps",
        )
        val positions = orderedIds.map { id ->
            dockLayout.indexOf("@+id/$id").also { index ->
                assertTrue("Missing dock button $id", index >= 0)
            }
        }
        assertTrue("Dock order changed", positions.zipWithNext().all { (left, right) -> left < right })
        orderedIds.forEach { id ->
            assertDimensionAtLeast(dockLayout, id, "layout_width", 48)
            assertDimensionAtLeast(dockLayout, id, "layout_height", 48)
        }

        val primaryActions = elementBlock(dockLayout, "classicDockPrimaryActions")
        assertTrue(primaryActions.contains("android:gravity=\"center\""))
        assertTrue(primaryActions.contains("android:layout_weight=\"1\""))
        assertFalse(primaryActions.contains("@+id/btnApps"))
        assertTrue(openingTag(dockLayout, "btnSettings").contains("@drawable/ic_classic_settings"))
        listOf("btnMusic", "btnPhone", "btnWeb", "btnSettings", "btnHome", "btnProfile").forEach { id ->
            assertTrue(
                "$id must keep 16dp from the previous dock action",
                openingTag(dockLayout, id).contains("android:layout_marginTop=\"16dp\"")
            )
        }
    }

    @Test
    fun classicMusicUsesFullBleedBackgroundAndFiveStableControls() {
        val backgroundPosition = layout.indexOf("@+id/musicAnimatedBackground")
        val contentPosition = layout.indexOf("@+id/musicWidget")
        assertTrue("Gradient must be behind the padded content", backgroundPosition < contentPosition)
        assertTrue(openingTag(layout, "musicAnimatedBackground").contains("layout_width=\"match_parent\""))
        assertTrue(openingTag(layout, "musicAnimatedBackground").contains("layout_height=\"match_parent\""))
        assertTrue(openingTag(layout, "musicWidget").contains("android:paddingHorizontal=\"14dp\""))
        assertTrue(openingTag(layout, "musicWidget").contains("android:paddingVertical=\"6dp\""))

        val orderedIds = listOf("btnShuffle", "btnPrev", "btnPlayPause", "btnNext", "btnRepeat")
        val positions = orderedIds.map { layout.indexOf("@+id/$it") }
        assertTrue("Music controls are missing", positions.all { it >= 0 })
        assertTrue("Music controls order changed", positions.zipWithNext().all { (left, right) -> left < right })
        orderedIds.forEach { id ->
            assertDimensionAtLeast(layout, id, "layout_width", 48)
            assertDimensionAtLeast(layout, id, "layout_height", 48)
        }
        assertDimensionAtLeast(layout, "controlsLayout", "layout_height", 64)
        assertDimensionAtLeast(layout, "btnPlayPause", "layout_width", 64)
        assertDimensionAtLeast(layout, "btnPlayPause", "layout_height", 64)
        listOf("btnPrev", "btnNext", "btnShuffle", "btnRepeat").forEach { id ->
            assertDimensionAtLeast(layout,id,"layout_width",52)
            assertDimensionAtLeast(layout,id,"layout_height",52)
        }
        assertTrue(openingTag(layout, "btnShuffle").contains("@drawable/ic_classic_shuffle"))
        assertTrue(openingTag(layout, "btnRepeat").contains("@drawable/ic_classic_repeat"))
        assertDimensionAtLeast(layout, "classicTimeline", "layout_height", 48)
        assertTrue(openingTag(layout, "progressContainer").contains("android:layout_height=\"match_parent\""))
    }

    @Test
    fun classicMusicMetadataIsReadable() {
        assertTrue(openingTag(layout, "cardAlbum").contains("android:layout_width=\"112dp\""))
        assertTrue(openingTag(layout, "cardAlbum").contains("android:layout_height=\"112dp\""))
        assertTrue(openingTag(layout, "txtSongName").contains("android:textSize=\"27sp\""))
        assertTrue(openingTag(layout, "txtArtistAndAlbum").contains("android:textSize=\"18sp\""))
        assertTrue(openingTag(layout, "txtNextTrack").contains("android:textSize=\"16sp\""))
        listOf("txtSongName", "txtArtistAndAlbum", "txtNextTrack").forEach { id ->
            val tag = openingTag(layout, id)
            assertTrue("$id must stay on one line", tag.contains("android:maxLines=\"1\""))
            assertTrue("$id must ellipsize", tag.contains("android:ellipsize=\"end\""))
        }
        assertTrue(openingTag(layout, "txtNextTrack").contains("android:visibility=\"gone\""))
    }

    @Test
    fun classicProgressUsesOriginalTrackWithoutContrastCapsule() {
        assertFalse(layout.contains("@+id/musicProgressContrastBase"))
        assertFalse(layout.contains("@drawable/bg_classic_music_progress_contrast"))
        assertFalse(
            File("src/main/res/drawable/bg_classic_music_progress_contrast.xml").exists()
        )
    }

    @Test
    fun classicProgressStylesAreMoreVisibleWithoutShrinkingSeekTarget() {
        assertTrue(
            openingTag(layout, "musicProgress").contains("android:layout_height=\"14dp\"")
        )
        assertTrue(
            openingTag(layout, "musicProgressBlock").contains("android:layout_height=\"14dp\"")
        )
        assertTrue(
            openingTag(layout, "musicProgressRing").contains("android:layout_height=\"0dp\"")
        )
        assertDimensionAtLeast(layout, "classicTimeline", "layout_height", 48)
        assertTrue(openingTag(layout, "progressContainer").contains("android:layout_height=\"match_parent\""))
        assertTrue(openingTag(layout, "musicProgressTouch").contains("android:layout_height=\"match_parent\""))
    }

    @Test
    fun frequentMusicAndVolumeControlsRemainTouchable() {
        listOf("btnPrev", "btnPlayPause", "btnNext", "btnVolumeDown", "btnVolumeUp").forEach { id ->
            assertDimensionAtLeast(layout, id, "layout_width", 48)
            assertDimensionAtLeast(layout, id, "layout_height", 48)
        }
        assertDimensionAtLeast(layout, "classicVolumeSeek", "layout_height", 48)
    }

    @Test
    fun connectivityRowsAreFullWidthSettingsTargets() {
        listOf("rowBluetooth", "rowWifi", "rowGps").forEach { id ->
            val tag = openingTag(layout, id)
            assertTrue("$id must be clickable", tag.contains("android:clickable=\"true\""))
            assertTrue("$id must be focusable", tag.contains("android:focusable=\"true\""))
            assertTrue(
                "$id must expose touch feedback",
                tag.contains("android:background=\"?attr/selectableItemBackground\"")
            )
        }
    }

    @Test
    fun activeTextRemainsReadable() {
        listOf("txtSongName", "txtClassicSpeed", "txtWeatherTemperature", "txtBluetoothTitle").forEach { id ->
            assertTextSizeAtLeast(layout, id, 14)
        }
    }

    private fun assertDimensionAtLeast(layout: String, id: String, attribute: String, minimum: Int) {
        val rawValue = Regex("""android:$attribute="([^"]+)"""")
            .find(openingTag(layout, id))
            ?.groupValues
            ?.get(1)
        val value = when {
            rawValue?.endsWith("dp") == true -> rawValue.removeSuffix("dp").toIntOrNull()
            rawValue?.startsWith("@dimen/") == true -> {
                val name = rawValue.substringAfter("@dimen/")
                Regex("""<dimen name="$name">(\d+)dp</dimen>""")
                    .find(File("src/main/res/values/dimens.xml").readText())
                    ?.groupValues
                    ?.get(1)
                    ?.toInt()
            }
            else -> null
        }
        assertTrue("$id $attribute was $value dp", value != null && value >= minimum)
    }

    private fun assertTextSizeAtLeast(layout: String, id: String, minimum: Int) {
        val value = Regex("""android:textSize="(\d+)sp"""")
            .find(openingTag(layout, id))
            ?.groupValues
            ?.get(1)
            ?.toInt()
        assertTrue("$id textSize was $value sp", value != null && value >= minimum)
    }

    private fun openingTag(layout: String, id: String): String {
        val marker = """android:id="@+id/$id"""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        val start = layout.lastIndexOf('<', markerIndex)
        val end = layout.indexOf('>', markerIndex)
        return layout.substring(start, end + 1)
    }

    private fun elementBlock(layout: String, id: String): String {
        val opening = openingTag(layout, id)
        val start = layout.indexOf(opening)
        val tagName = opening.substringAfter('<').takeWhile { !it.isWhitespace() && it != '>' }
        val end = layout.indexOf("</$tagName>", start)
        require(end >= 0) { "Missing closing tag for $id" }
        return layout.substring(start, end + tagName.length + 3)
    }
}
