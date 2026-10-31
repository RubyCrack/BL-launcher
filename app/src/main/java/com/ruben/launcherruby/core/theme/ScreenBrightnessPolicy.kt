package com.ruben.launcherruby.core.theme

import android.view.Window
import android.view.WindowManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

internal object ScreenBrightnessPolicy {
    fun normalizedLevel(value: Int): Int = value.coerceIn(10, 100)
    fun seekProgress(level: Int): Int = normalizedLevel(level) - 10
    fun levelFromSeek(progress: Int): Int = (progress + 10).coerceIn(10, 100)
    fun windowBrightness(value: Int): Float = normalizedLevel(value) / 100f

    fun storedBrightness(profilePrefs: ProfilePrefsManager): Float =
        if (profilePrefs.getString(Prefs.Key.BRILLO_MODO, Prefs.Default.BRILLO_MODO) == "manual") {
            windowBrightness(profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, Prefs.Default.BRILLO_VALOR))
        } else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

    fun apply(window: Window, profilePrefs: ProfilePrefsManager) {
        window.attributes = window.attributes.apply { screenBrightness = storedBrightness(profilePrefs) }
    }
}
