package com.ruben.launcherruby.core.theme

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

object MotionSettingsManager {

    const val MODE_LOW = "low"
    const val MODE_MEDIUM = "medium"
    const val MODE_HIGH = "high"
    const val MODE_OFF = "off"
    const val MODE_CUSTOM = "custom"

    // Aliases legacy: prefs antiguas usaban normal/reduced.
    const val MODE_NORMAL = MODE_MEDIUM
    const val MODE_REDUCED = MODE_LOW

    /**
     * Estado resuelto de las 7 capacidades de movimiento. Es la única fuente de
     * verdad que consumen Home/Main: para los presets se deriva del tier, para
     * MODE_CUSTOM se lee de las preferencias por-efecto del perfil.
     */
    data class MotionConfig(
        val touch: Boolean,
        val transitions: Boolean,
        val ambient: Boolean,
        val glow: Boolean,
        val fft: Boolean,
        val canvas: Boolean,
        val map: Boolean
    )

    fun normalize(mode: String?): String =
        when (mode) {
            "reduced", MODE_LOW -> MODE_LOW
            "normal", MODE_MEDIUM -> MODE_MEDIUM
            MODE_HIGH -> MODE_HIGH
            MODE_OFF -> MODE_OFF
            MODE_CUSTOM -> MODE_CUSTOM
            else -> MODE_MEDIUM
        }

    /** Capacidades de cada preset. CUSTOM no es un preset: se resuelve con [config]. */
    fun presetConfig(mode: String?): MotionConfig =
        when (normalize(mode)) {
            MODE_OFF -> MotionConfig(false, false, false, false, false, false, false)
            MODE_LOW -> MotionConfig(touch = true, transitions = true, ambient = false, glow = false, fft = false, canvas = false, map = false)
            MODE_HIGH -> MotionConfig(true, true, true, true, true, true, true)
            // MEDIUM (y CUSTOM como fallback sin prefs): ambient sí, decorativos no.
            else -> MotionConfig(touch = true, transitions = true, ambient = true, glow = false, fft = false, canvas = false, map = false)
        }

    /**
     * Config resuelta para el perfil activo. Si el modo es CUSTOM lee los 7
     * interruptores por-efecto; si es un preset, deriva del tier.
     */
    fun config(profilePrefs: ProfilePrefsManager): MotionConfig {
        val mode = normalize(profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE))
        if (mode != MODE_CUSTOM) return presetConfig(mode)
        // Seed por defecto = MEDIUM, igual que el preset por defecto.
        val seed = presetConfig(MODE_MEDIUM)
        return MotionConfig(
            touch = profilePrefs.getBoolean(Prefs.Key.MOTION_CUSTOM_TOUCH, seed.touch),
            transitions = profilePrefs.getBoolean(Prefs.Key.MOTION_CUSTOM_TRANSITIONS, seed.transitions),
            ambient = profilePrefs.getBoolean(Prefs.Key.MOTION_CUSTOM_AMBIENT, seed.ambient),
            glow = profilePrefs.getBoolean(Prefs.Key.MOTION_CUSTOM_GLOW, seed.glow),
            fft = profilePrefs.getBoolean(Prefs.Key.MOTION_CUSTOM_FFT, seed.fft),
            canvas = profilePrefs.getBoolean(Prefs.Key.MOTION_CUSTOM_CANVAS, seed.canvas),
            map = profilePrefs.getBoolean(Prefs.Key.MOTION_CUSTOM_MAP, seed.map)
        )
    }

    // ── Helpers legacy basados en mode (presets). Los consumidores que deban
    //    respetar CUSTOM usan config()/MotionConfig, no estas funciones. ──
    fun allowsAmbientMotion(mode: String?): Boolean = presetConfig(mode).ambient

    fun allowsDecorativeMotion(mode: String?): Boolean = presetConfig(mode).glow

    fun allowsTouchFeedback(mode: String?): Boolean = normalize(mode) != MODE_OFF

    fun allowsScreenTransitions(mode: String?): Boolean = normalize(mode) != MODE_OFF
}
