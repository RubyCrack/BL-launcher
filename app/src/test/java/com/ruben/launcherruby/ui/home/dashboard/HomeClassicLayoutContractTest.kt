package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeClassicLayoutContractTest {
    private val layout = File("src/main/res/layout/activity_home.xml").readText()

    @Test
    fun frequentMusicControlsAreAtLeast64Dp() {
        listOf("btnPlayPause", "btnPrev", "btnNext").forEach { id ->
            assertDimensionAtLeast(id, "layout_width", 64)
            assertDimensionAtLeast(id, "layout_height", 64)
        }
    }

    @Test
    fun mapAndSelectorTouchTargetsAreAtLeast48Dp() {
        listOf("btnMiUbicacion", "btnZoomIn", "btnZoomOut").forEach { id ->
            assertDimensionAtLeast(id, "layout_width", 48)
            assertDimensionAtLeast(id, "layout_height", 48)
        }
        assertDimensionAtLeast("btnSelectorMusica", "layout_height", 48)
    }

    @Test
    fun activeWarningsAndMetadataRemainReadable() {
        assertTextSizeAtLeast("txtThermalWarningGlobal", 14)
        assertTextSizeAtLeast("txtMiniArtista", 14)
        assertTextSizeAtLeast("txtVelocidad", 20)
    }

    @Test
    fun iconOnlyMusicControlsHaveAccessibleDescriptions() {
        listOf("btnSelectorMusica", "btnPlayPause", "btnPrev", "btnNext").forEach { id ->
            assertTrue(
                "$id is missing contentDescription",
                openingTag(id).contains("""android:contentDescription=""")
            )
        }
    }

    private fun assertDimensionAtLeast(id: String, attribute: String, minimum: Int) {
        val value = Regex("""android:$attribute="(\d+)dp"""")
            .find(openingTag(id))
            ?.groupValues
            ?.get(1)
            ?.toInt()
        assertTrue("$id $attribute was $value dp", value != null && value >= minimum)
    }

    private fun assertTextSizeAtLeast(id: String, minimum: Int) {
        val value = Regex("""android:textSize="(\d+)sp"""")
            .find(openingTag(id))
            ?.groupValues
            ?.get(1)
            ?.toInt()
        assertTrue("$id textSize was $value sp", value != null && value >= minimum)
    }

    private fun openingTag(id: String): String {
        val marker = """android:id="@+id/$id""""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        val start = layout.lastIndexOf('<', markerIndex)
        val end = layout.indexOf('>', markerIndex)
        return layout.substring(start, end + 1)
    }
}
