package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBackgroundSettingsContractTest {
    private val layout = File("src/main/res/layout/tab_features_music.xml").readText()
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt"
    ).readText()

    @Test
    fun widgetBackgroundSelectorUsesTheSharedSegmentStyle() {
        assertTrue(layout.contains("android:id=\"@+id/rowMusicBackgroundStyle\""))
        listOf("btnMusicBackgroundGradient", "btnMusicBackgroundArtwork").forEach { id ->
            assertTrue(openingTag(id).contains("style=\"@style/Widget.BL.Settings.SegmentOption\""))
        }
    }

    @Test
    fun controllerReadsAndWritesTheProfiledStyleThroughThePolicy() {
        val method = methodBody("configureMusicBackgroundStyle")

        assertTrue(controller.contains("MusicBackgroundStylePolicy"))
        assertTrue(method.contains("MusicBackgroundStylePolicy.normalize"))
        assertTrue(method.contains("Prefs.Key.MUSIC_BACKGROUND_STYLE"))
        assertTrue(method.contains("profilePrefs.getString"))
        assertTrue(method.contains("profilePrefs.putString"))
    }

    @Test
    fun changingWidgetStyleDoesNotOverwriteCanvasPreference() {
        assertFalse(
            methodBody("configureMusicBackgroundStyle").contains("MUSIC_CANVAS_BACKGROUND")
        )
    }

    @Test
    fun changingDynamicBackgroundModeDoesNotOverwriteCanvasPreference() {
        assertFalse(
            methodBody("configureDynamicAlbumBackground").contains("MUSIC_CANVAS_BACKGROUND")
        )
    }

    @Test
    fun canvasInitializationKeepsTheStoredSelection() {
        val initialization = methodBody("configureCanvasBackground")
            .substringBefore("binding.btnMusicCanvasOff.setOnClickListener")

        assertFalse(initialization.contains("profilePrefs.putBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND"))
        assertTrue(initialization.contains("updateCanvasBackgroundSelection(\n            binding,\n            storedCanvasOn"))
    }

    private fun openingTag(id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        return layout.substring(layout.lastIndexOf('<', markerIndex), layout.indexOf('>', markerIndex) + 1)
    }

    private fun methodBody(name: String): String {
        val start = controller.indexOf("private fun $name")
        require(start >= 0) { "Missing method $name" }
        val openingBrace = controller.indexOf('{', start)
        var depth = 0
        for (index in openingBrace until controller.length) {
            when (controller[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return controller.substring(start, index + 1)
                }
            }
        }
        error("Unclosed method $name")
    }
}
