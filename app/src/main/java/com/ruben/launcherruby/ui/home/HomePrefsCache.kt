package com.ruben.launcherruby.ui.home

import android.content.SharedPreferences
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.ui.home.music.MusicBackgroundStylePolicy

/**
 * HomePrefsCache — snapshot de las preferencias que HomeActivity consulta en hot-paths
 * (onMusicStateChanged, render de telemetría, reloj cada 30 s, etc.).
 *
 * Antes vivían como ~11 campos `cached*` dispersos en HomeActivity, leídos en onResume()
 * y consultados con fallback `?: profilePrefs.get(...)`. Centralizar el snapshot:
 *  - mantiene las lecturas de disco fuera del Main Thread en rutas frecuentes (§10.1/§12.1),
 *  - saca estado de configuración fuera de la Activity (paso 2 del troceado de HomeActivity).
 *
 * Comportamiento preservado: los campos se rellenan en el constructor (mismo valor que
 * leería el antiguo fallback, porque las prefs no cambian entre onCreate y el primer
 * onResume) y se re-leen con refresh() en cada onResume(). Al quedar siempre poblados,
 * los call-sites ya no necesitan el `?:` defensivo.
 *
 * Nota: algunas preferencias de hardware salen de `prefs` (global); el resto usa
 * `profilePrefs` (perfilado), igual que en el código original.
 */
class HomePrefsCache(
    private val profilePrefs: ProfilePrefsManager,
    private val prefs: SharedPreferences
) {
    var animatedBgMode = Prefs.Default.ANIMATED_BG_MODE
        private set
    var globalDynamicBackground = Prefs.Default.GLOBAL_DYNAMIC_BACKGROUND
        private set
    var musicCanvasBackground = Prefs.Default.MUSIC_CANVAS_BACKGROUND
        private set
    var musicCanvasIntensity = Prefs.Default.MUSIC_CANVAS_INTENSITY
        private set
    var musicProgressStyle = Prefs.Default.MUSIC_PROGRESS_STYLE
        private set
    var musicBackgroundStyle = Prefs.Default.MUSIC_BACKGROUND_STYLE
        private set
    var waveMode = Prefs.Default.WAVE_MODE
        private set
    var uiTheme = Prefs.Default.UI_THEME
        private set
    var motionMode = MotionSettingsManager.normalize(Prefs.Default.MOTION_MODE)
        private set
    var motion = MotionSettingsManager.presetConfig(Prefs.Default.MOTION_MODE)
        private set
    var reduceMotionWhileDriving = Prefs.Default.REDUCE_MOTION_WHILE_DRIVING
        private set
    var showMusicWidget = true
        private set
    var vinylEffect = Prefs.Default.VINYL_EFFECT
        private set
    var formatoHora = Prefs.Default.FORMATO_HORA
        private set
    var velocidadEsKm = true
        private set
    var velocimetroVisible = true
        private set
    var mapFusionOn = Prefs.Default.MAP_FUSION_ON
        private set
    var ledMode = Prefs.Default.LED_MODE
        private set
    var ledStaticColor = Prefs.Default.LED_STATIC_COLOR
        private set
    var neonGlowOn = Prefs.Default.NEON_GLOW_ON
        private set
    var thermalGlowOn = Prefs.Default.THERMAL_GLOW_ON
        private set
    var metalGlowOn = Prefs.Default.METAL_GLOW_ON
        private set
    var thermalWatchdogOn = Prefs.Default.THERMAL_WATCHDOG_ON
        private set
    var performanceTachoWidget = Prefs.Default.PERFORMANCE_TACHO_WIDGET
        private set

    init { refresh() }

    /** Re-lee el snapshot completo. Llamar desde onResume(). */
    fun refresh() {
        com.ruben.launcherruby.core.theme.ThemeManager.syncAutomaticTheme(profilePrefs)
        animatedBgMode = profilePrefs.getInt(
            Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE
        )
        globalDynamicBackground = profilePrefs.getBoolean(
            Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, Prefs.Default.GLOBAL_DYNAMIC_BACKGROUND
        )
        musicCanvasBackground = profilePrefs.getBoolean(
            Prefs.Key.MUSIC_CANVAS_BACKGROUND, Prefs.Default.MUSIC_CANVAS_BACKGROUND
        )
        musicCanvasIntensity = profilePrefs.getString(
            Prefs.Key.MUSIC_CANVAS_INTENSITY, Prefs.Default.MUSIC_CANVAS_INTENSITY
        )
        musicProgressStyle = profilePrefs.getString(
            Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE
        )
        musicBackgroundStyle = MusicBackgroundStylePolicy.normalize(
            profilePrefs.getString(
                Prefs.Key.MUSIC_BACKGROUND_STYLE, Prefs.Default.MUSIC_BACKGROUND_STYLE
            )
        )
        waveMode = profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE)
        uiTheme = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        motionMode = MotionSettingsManager.normalize(
            profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)
        )
        motion = MotionSettingsManager.config(profilePrefs)
        reduceMotionWhileDriving = profilePrefs.getBoolean(
            Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, Prefs.Default.REDUCE_MOTION_WHILE_DRIVING
        )
        showMusicWidget = profilePrefs.getBoolean(Prefs.Key.SHOW_MUSIC_WIDGET, true)
        vinylEffect = profilePrefs.getBoolean(Prefs.Key.VINYL_EFFECT, Prefs.Default.VINYL_EFFECT)
        formatoHora = profilePrefs.getString(Prefs.Key.FORMATO_HORA, Prefs.Default.FORMATO_HORA)
        velocidadEsKm = profilePrefs.getString(Prefs.Key.UNIDAD_VEL, Prefs.Default.UNIDAD_VEL) == "km"
        // FIX-AUDIT-1b: clave perfilada → leer por profilePrefs, igual que se escribe en Settings.
        // Mismo bug que MAP_FUSION_ON (FIX-AUDIT-1): se leía de `prefs` global y el toggle de
        // velocímetro en Settings no tenía efecto en HomeActivity.
        velocimetroVisible = profilePrefs.getBoolean(Prefs.Key.VELOCIMETRO_ON, true)
        mapFusionOn = profilePrefs.getBoolean(Prefs.Key.MAP_FUSION_ON, Prefs.Default.MAP_FUSION_ON)
        ledMode = prefs.getSafeString(Prefs.Key.LED_MODE, Prefs.Default.LED_MODE)
        ledStaticColor = prefs.getInt(Prefs.Key.LED_STATIC_COLOR, Prefs.Default.LED_STATIC_COLOR)
        neonGlowOn = profilePrefs.getBoolean(Prefs.Key.NEON_GLOW_ON, Prefs.Default.NEON_GLOW_ON)
        thermalGlowOn = profilePrefs.getBoolean(Prefs.Key.THERMAL_GLOW_ON, Prefs.Default.THERMAL_GLOW_ON)
        metalGlowOn = profilePrefs.getBoolean(Prefs.Key.METAL_GLOW_ON, Prefs.Default.METAL_GLOW_ON)
        thermalWatchdogOn = prefs.getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, Prefs.Default.THERMAL_WATCHDOG_ON)
        performanceTachoWidget = profilePrefs.getString(Prefs.Key.PERFORMANCE_TACHO_WIDGET, Prefs.Default.PERFORMANCE_TACHO_WIDGET)
    }
}
