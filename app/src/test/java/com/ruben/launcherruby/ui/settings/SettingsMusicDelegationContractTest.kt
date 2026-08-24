package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsMusicDelegationContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt"
    ).readText()

    @Test
    fun facadeDelegatesBackgroundBindingAndTeardown() {
        assertTrue(controller.contains("backgroundController.bind(binding)"))
        assertTrue(controller.contains("backgroundController.dismissDialogs()"))
    }

    @Test
    fun facadeDoesNotOwnBackgroundProfiledKeys() {
        listOf(
            "Prefs.Key.ANIMATED_BG_MODE",
            "Prefs.Key.MUSIC_BACKGROUND_STYLE",
            "Prefs.Key.MUSIC_CANVAS_BACKGROUND",
            "Prefs.Key.MUSIC_CANVAS_INTENSITY"
        ).forEach { key -> assertFalse(controller.contains(key)) }
    }
}
