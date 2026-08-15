package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRadioModePresetTest {

    @Test
    fun presetPreservesEveryExistingPreferenceValue() {
        assertEquals(
            SettingsRadioModePreset(
                true, true, Prefs.BG_MODE_OFF, "simulated", "line",
                "com.jancar.radio", false, false, false
            ),
            SettingsRadioModePresetPolicy.resolve("com.jancar.radio")
        )
    }

    @Test
    fun presetLeavesMusicPackageNullWhenNoNativeRadioExists() {
        assertEquals(null, SettingsRadioModePresetPolicy.resolve(null).musicPackage)
    }
}
