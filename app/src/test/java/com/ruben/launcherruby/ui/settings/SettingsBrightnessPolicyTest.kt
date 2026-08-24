package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsBrightnessPolicyTest {
    @Test
    fun brightnessClampsToAndroidNineSafeRange() {
        assertEquals(10, SettingsBrightnessPolicy.normalizedLevel(-1))
        assertEquals(55, SettingsBrightnessPolicy.normalizedLevel(55))
        assertEquals(100, SettingsBrightnessPolicy.normalizedLevel(120))
        assertEquals(0, SettingsBrightnessPolicy.seekProgress(10))
        assertEquals(90, SettingsBrightnessPolicy.seekProgress(100))
        assertEquals(10, SettingsBrightnessPolicy.levelFromSeek(0))
        assertEquals(100, SettingsBrightnessPolicy.levelFromSeek(90))
        assertEquals(0.1f, SettingsBrightnessPolicy.windowBrightness(0), 0.0001f)
        assertEquals(1.0f, SettingsBrightnessPolicy.windowBrightness(100), 0.0001f)
    }
}
