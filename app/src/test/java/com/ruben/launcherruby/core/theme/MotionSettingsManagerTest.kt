package com.ruben.launcherruby.core.theme

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
            MotionSettingsManager.MotionConfig(false, false, false, false, false),
            MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_OFF)
        )
        assertEquals(
            MotionSettingsManager.MotionConfig(true, true, false, false, false),
            MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_LOW)
        )
        assertEquals(
            MotionSettingsManager.MotionConfig(true, true, true, false, false),
            MotionSettingsManager.presetConfig(MotionSettingsManager.MODE_MEDIUM)
        )
        assertEquals(
            MotionSettingsManager.MotionConfig(true, true, true, true, true),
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

    @Test
    fun switchToCustomSeedsPresetValuesAndPersistsToggledKey() {
        val prefs = mockk<ProfilePrefsManager>(relaxed = true)
        every { prefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE) } returns MotionSettingsManager.MODE_LOW

        MotionSettingsManager.switchToCustom(prefs, Prefs.Key.MOTION_CUSTOM_AMBIENT, true)

        verify { prefs.putBoolean(Prefs.Key.MOTION_CUSTOM_TOUCH, true) }
        verify { prefs.putBoolean(Prefs.Key.MOTION_CUSTOM_TRANSITIONS, true) }
        verify { prefs.putBoolean(Prefs.Key.MOTION_CUSTOM_AMBIENT, false) }
        verify { prefs.putBoolean(Prefs.Key.MOTION_CUSTOM_CANVAS, false) }
        verify { prefs.putBoolean(Prefs.Key.MOTION_CUSTOM_MAP, false) }
        verify { prefs.putBoolean(Prefs.Key.MOTION_CUSTOM_AMBIENT, true) }
        verify { prefs.putString(Prefs.Key.MOTION_MODE, MotionSettingsManager.MODE_CUSTOM) }
    }

    @Test
    fun reduceWhileDrivingReadsAndWritesProfilePreference() {
        val prefs = mockk<ProfilePrefsManager>(relaxed = true)
        every { prefs.getBoolean(Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, Prefs.Default.REDUCE_MOTION_WHILE_DRIVING) } returns true

        assertTrue(MotionSettingsManager.reduceWhileDriving(prefs))
        MotionSettingsManager.setReduceWhileDriving(prefs, false)
        verify { prefs.putBoolean(Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, false) }
    }
}
