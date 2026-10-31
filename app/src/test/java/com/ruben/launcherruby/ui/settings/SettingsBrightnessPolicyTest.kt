package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.theme.ScreenBrightnessPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsBrightnessPolicyTest {
    @Test
    fun brightnessClampsToAndroidNineSafeRange() {
        assertEquals(10, ScreenBrightnessPolicy.normalizedLevel(-1))
        assertEquals(55, ScreenBrightnessPolicy.normalizedLevel(55))
        assertEquals(100, ScreenBrightnessPolicy.normalizedLevel(120))
        assertEquals(0, ScreenBrightnessPolicy.seekProgress(10))
        assertEquals(60, ScreenBrightnessPolicy.seekProgress(70))
        assertEquals(90, ScreenBrightnessPolicy.seekProgress(100))
        assertEquals(10, ScreenBrightnessPolicy.levelFromSeek(0))
        assertEquals(70, ScreenBrightnessPolicy.levelFromSeek(60))
        assertEquals(100, ScreenBrightnessPolicy.levelFromSeek(90))
        assertEquals(0.1f, ScreenBrightnessPolicy.windowBrightness(0), 0.0001f)
        assertEquals(0.7f, ScreenBrightnessPolicy.windowBrightness(70), 0.0001f)
        assertEquals(1.0f, ScreenBrightnessPolicy.windowBrightness(100), 0.0001f)
    }
}
