package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRadioModePresetTest {

    @Test
    fun presetPreservesEveryExistingPreferenceValue() {
        val resolved = SettingsRadioModePresetPolicy.resolve("com.jancar.radio")

        assertEquals(
            SettingsRadioModePreset(
                true, true, Prefs.BG_MODE_OFF, "simulated", "line",
                "com.jancar.radio", false, false, false
            ),
            resolved
        )
        assertEquals(Prefs.BG_MODE_OFF, resolved.animatedBackgroundMode)
    }

    @Test
    fun presetLeavesMusicPackageNullWhenNoNativeRadioExists() {
        assertEquals(null, SettingsRadioModePresetPolicy.resolve(null).musicPackage)
    }
}
