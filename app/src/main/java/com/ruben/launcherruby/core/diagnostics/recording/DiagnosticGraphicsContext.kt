package com.ruben.launcherruby.core.diagnostics.recording

import android.content.Context
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.dashboardStyle
import com.ruben.launcherruby.core.theme.MotionSettingsManager
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.maps.FreeformMapWindowLauncher
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.ui.home.map.HomeMapSurfacePolicy

/** Keeps no Activity/View reference. A recreated Home owns a new token. */
internal class DiagnosticHomeContextRegistry {
    data class State(
        val token: Long = 0L,
        val dashboard: String = "unknown",
        val foreground: Boolean = false,
        val applied: Map<String, String> = emptyMap(),
        val canvas: Boolean = false,
        val playing: Boolean = false,
        val vinylSpinning: Boolean = false,
        val startup: Boolean = false,
        val speedSuppressed: Boolean = false
    )
    @Volatile var current = State()
        private set
    @Synchronized fun register(dashboard: String): Long {
        current = State(token = current.token + 1L, dashboard = dashboard)
        return current.token
    }
    @Synchronized fun setForeground(token: Long, foreground: Boolean) {
        if (current.token == token) current = current.copy(foreground = foreground)
    }
    @Synchronized fun setVinylSpinning(token: Long, spinning: Boolean) {
        if (current.token == token) current = current.copy(vinylSpinning = spinning)
    }
    @Synchronized fun apply(token: Long, values: Map<String, String>) {
        if (current.token == token) current = current.copy(applied = values.toMap())
    }
    @Synchronized fun motion(token: Long, canvas: Boolean, playing: Boolean, startup: Boolean, speedSuppressed: Boolean) {
        val previous = current
        if (previous.token != token) return
        if (previous.canvas == canvas && previous.playing == playing &&
            previous.startup == startup && previous.speedSuppressed == speedSuppressed
        ) return
        current = previous.copy(canvas = canvas, playing = playing, startup = startup, speedSuppressed = speedSuppressed)
    }
}

internal data class DiagnosticGraphicsSnapshot(val configured: String, val applied: String, val runtime: String) {
    val lines: List<String> get() = listOf(configured, applied, runtime)
    val signature: String get() = "$configured|$applied|$runtime"
}

private val unsafeGraphicToken = Regex("[^A-Za-z0-9._:-]")
private fun graphicToken(value: String): String = value.take(48).replace(unsafeGraphicToken, "_")
private fun graphicValues(values: Map<String, String>): String =
    values.entries.joinToString(" ") { (key, value) -> "${graphicToken(key)}=${graphicToken(value)}" }

internal fun graphicsSnapshot(
    configured: Map<String, String>,
    home: DiagnosticHomeContextRegistry.State,
    thermalLevel: String,
    decorativeIntervalMs: String,
    reverse: Boolean
): DiagnosticGraphicsSnapshot {
    val pending = if (home.applied.isEmpty()) "unknown" else home.applied.any { (key, value) -> configured[key] != value }.toString()
    return DiagnosticGraphicsSnapshot(
        "GRAPHICS_CONFIG ${graphicValues(configured)}",
        "GRAPHICS_APPLIED ${graphicValues(home.applied).ifEmpty { "unknown=true" }}",
        "GRAPHICS_RUNTIME homeDashboard=${graphicToken(home.dashboard)} homeResumed=${home.foreground} " +
            "configurationPending=$pending thermalLevel=$thermalLevel decorativeIntervalMs=$decorativeIntervalMs " +
            "speedSuppressed=${home.speedSuppressed} reverseActive=$reverse musicPlaying=${home.playing} " +
            "vinylSpinning=${home.vinylSpinning} " +
            "canvasVisible=${home.foreground && home.canvas && !reverse} startupMotionAllowed=${home.foreground && home.startup}"
    )
}

internal object DiagnosticGraphicsContext {
    val home = DiagnosticHomeContextRegistry()

    private fun animationScale(context: Context, key: String): String = runCatching {
        android.provider.Settings.Global.getFloat(context.contentResolver, key, 1f).toString()
    }.getOrDefault("unknown")

    /** Reads preferences off Main, at the existing diagnostic sample cadence. */
    fun capture(context: Context): DiagnosticGraphicsSnapshot {
        val profile = ProfilePrefsManager(context)
        val profileId = profile.activeProfile
        val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val motion = MotionSettingsManager.config(profile)
        val dashboard = profile.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        val cardMapEnabled = profile.getBoolean(Prefs.Key.CARD_MAP_ENABLED, Prefs.Default.CARD_MAP_ENABLED)
        val cardFreeformMap = profile.getBoolean(Prefs.Key.CARD_FREEFORM_MAP_ENABLED, Prefs.Default.CARD_FREEFORM_MAP_ENABLED)
        val freeformSupported = FreeformMapWindowLauncher.isFreeformSupported(context)
        val cardMapMode = HomeMapSurfacePolicy.cardMapMode(dashboard, cardMapEnabled, cardFreeformMap, freeformSupported)
        val configured = linkedMapOf(
            "profile" to profileId,
            "dashboard" to dashboard,
            "cardMapEnabled" to cardMapEnabled.toString(),
            "cardFreeformMap" to cardFreeformMap.toString(),
            "freeformSupported" to freeformSupported.toString(),
            "cardMapMode" to cardMapMode.wireValue,
            "mapDynamicZoom" to profile.getBoolean(Prefs.Key.MAP_DYNAMIC_ZOOM, Prefs.Default.MAP_DYNAMIC_ZOOM).toString(),
            "mapSurfaceEnabled" to HomeMapSurfacePolicy.requiresMap(dashboard, cardMapEnabled).toString(),
            "quality" to profile.dashboardStyle(dashboard),
            "theme" to profile.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME),
            "motion" to MotionSettingsManager.normalize(profile.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)),
            "touch" to motion.touch.toString(), "transitions" to motion.transitions.toString(),
            "ambient" to motion.ambient.toString(), "canvas" to motion.canvas.toString(), "mapMotion" to motion.map.toString(),
            "reduceDriving" to profile.getBoolean(Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, Prefs.Default.REDUCE_MOTION_WHILE_DRIVING).toString(),
            "vinyl" to profile.getBoolean(Prefs.Key.VINYL_EFFECT, Prefs.Default.VINYL_EFFECT).toString(),
            "waveMode" to profile.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE),
            "animatedBg" to profile.getInt(Prefs.Key.ANIMATED_BG_MODE, Prefs.Default.ANIMATED_BG_MODE).toString(),
            "dynamicBg" to profile.getBoolean(Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND, Prefs.Default.GLOBAL_DYNAMIC_BACKGROUND).toString(),
            "musicCanvas" to profile.getBoolean(Prefs.Key.MUSIC_CANVAS_BACKGROUND, Prefs.Default.MUSIC_CANVAS_BACKGROUND).toString(),
            "canvasIntensity" to profile.getString(Prefs.Key.MUSIC_CANVAS_INTENSITY, Prefs.Default.MUSIC_CANVAS_INTENSITY),
            "musicBackground" to profile.getString(Prefs.Key.MUSIC_BACKGROUND_STYLE, Prefs.Default.MUSIC_BACKGROUND_STYLE),
            "progress" to profile.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE),
            "neonGlow" to profile.getBoolean(Prefs.Key.NEON_GLOW_ON, Prefs.Default.NEON_GLOW_ON).toString(),
            "thermalGlow" to profile.getBoolean(Prefs.Key.THERMAL_GLOW_ON, Prefs.Default.THERMAL_GLOW_ON).toString(),
            "metalGlow" to profile.getBoolean(Prefs.Key.METAL_GLOW_ON, Prefs.Default.METAL_GLOW_ON).toString(),
            "mapStyle" to profile.getString(Prefs.Key.MAP_STYLE_MODE, Prefs.Default.MAP_STYLE_MODE),
            "radar" to profile.getBoolean(Prefs.Key.RADAR_ON, Prefs.Default.RADAR_ON).toString(),
            "fusion" to profile.getBoolean(Prefs.Key.MAP_FUSION_ON, Prefs.Default.MAP_FUSION_ON).toString(),
            "watchdog" to global.getBoolean(Prefs.Key.THERMAL_WATCHDOG_ON, Prefs.Default.THERMAL_WATCHDOG_ON).toString(),
            "radioReal" to global.getBoolean(Prefs.Key.RADIO_REAL_MODE, Prefs.Default.RADIO_REAL_MODE).toString(),
            "windowScale" to animationScale(context, android.provider.Settings.Global.WINDOW_ANIMATION_SCALE),
            "transitionScale" to animationScale(context, android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE),
            "animatorScale" to animationScale(context, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE)
        )
        val level = LauncherEventBus.health.value.thermalLevel
        return graphicsSnapshot(configured, home.current, level.name,
            ThermalRenderBudget.intervalMs(level)?.toString() ?: "off", JancarMcuEventMonitor.state.value.reverseActive)
    }
}
