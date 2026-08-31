package com.ruben.launcherruby.core.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MotionSettingsManagerTest {
    @Test
    fun normalizesLegacyAliasesAndUnknownModesToTheExistingSafeValues() {
        assertEquals(MotionSettingsManager.MODE_LOW, MotionSettingsManager.normalize("reduced"))
        assertEquals(MotionSettingsManager.MODE_LOW, MotionSettingsManager.normalize(MotionSettingsManager.MODE_LOW))
        assertEquals(MotionSettingsManager.MODE_MEDIUM, MotionSettingsManager.normalize("normal"))
        assertEquals(MotionSettingsManager.MODE_MEDIUM, MotionSettingsManager.normalize(MotionSettingsManager.MODE_MEDIUM))
        assertEquals(MotionSettingsManager.MODE_MEDIUM, MotionSettingsManager.normalize("unsupported"))
        assertEquals(MotionSettingsManager.MODE_MEDIUM, MotionSettingsManager.normalize(null))
    }

    @Test
    fun presetConfigurationsKeepEveryMotionCapabilityAtItsCurrentLevel() {
        assertEquals(
            MotionSettingsManager.MotionConfig(false, false, false, false, false, false, false),
            MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_OFF)
        )
        assertEquals(
            MotionSettingsManager.MotionConfig(true, true, false, false, false, false, false),
            MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_LOW)
        )
        assertEquals(
            MotionSettingsManager.MotionConfig(true, true, true, false, false, false, false),
            MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_MEDIUM)
        )
        assertEquals(
            MotionSettingsManager.MotionConfig(true, true, true, true, true, true, true),
            MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_HIGH)
        )
    }

    @Test
    fun legacyAliasesAndModeOnlyHelpersAreNotExposed() {
        val legacyFields = setOf("MODE_NORMAL", "MODE_REDUCED")
        val legacyMethods = setOf(
            "allowsAmbientMotion",
            "allowsDecorativeMotion",
            "allowsTouchFeedback",
            "allowsScreenTransitions"
        )

        assertFalse(MotionSettingsManager::class.java.fields.any { it.name in legacyFields })
        assertFalse(MotionSettingsManager::class.java.methods.any { it.name in legacyMethods })
    }
}
