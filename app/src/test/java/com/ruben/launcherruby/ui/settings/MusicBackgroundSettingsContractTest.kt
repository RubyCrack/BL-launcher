package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBackgroundSettingsContractTest {
    private val layout = File("src/main/res/layout/tab_features_music.xml").readText()
    private val backgroundController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicBackgroundController.kt"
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

        assertTrue(backgroundController.contains("MusicBackgroundStylePolicy"))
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

    @Test
    fun backgroundDelegateOwnsOnlyItsProfiledKeys() {
        listOf(
            "Prefs.Key.ANIMATED_BG_MODE",
            "Prefs.Key.MUSIC_BACKGROUND_STYLE",
            "Prefs.Key.MUSIC_CANVAS_BACKGROUND",
            "Prefs.Key.MUSIC_CANVAS_INTENSITY"
        ).forEach { key -> assertTrue(backgroundController.contains(key)) }
        assertFalse(backgroundController.contains("Prefs.Key.WAVE_MODE"))
        assertFalse(backgroundController.contains("Prefs.Key.MUSIC_PROGRESS_STYLE"))
    }

    private fun openingTag(id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        return layout.substring(layout.lastIndexOf('<', markerIndex), layout.indexOf('>', markerIndex) + 1)
    }

    private fun methodBody(name: String): String {
        val start = backgroundController.indexOf("private fun $name")
        require(start >= 0) { "Missing method $name" }
        val openingBrace = backgroundController.indexOf('{', start)
        var depth = 0
        for (index in openingBrace until backgroundController.length) {
            when (backgroundController[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return backgroundController.substring(start, index + 1)
                }
            }
        }
        error("Unclosed method $name")
    }
}
