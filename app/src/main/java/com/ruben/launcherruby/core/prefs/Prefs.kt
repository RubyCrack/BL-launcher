package com.ruben.launcherruby.core.prefs

/**
 * Prefs — fuente única de verdad para todas las claves de SharedPreferences.
 */
object Prefs {

    const val FILE = "launcher_prefs"

    object Key {
        // ── Perfiles ──────────────────────────────────────────────────────
        const val SESION_ACTIVA      = "sesion_activa"
        const val SESION_CONFIRMADA  = "sesion_confirmada"
        // Boot id (kernel) con el que se guardó la sesión: la sesión solo es válida
        // dentro del mismo arranque de la radio. Ver core/common/BootSessionPolicy.
        const val SESION_BOOT_ID     = "sesion_boot_id"
        const val PERFIL_ACTIVO      = "perfil_activo"
        const val PERFIL_POR_DEFECTO = "perfil_por_defecto"
        const val NOMBRE_PAPA        = "nombre_papa"
        const val NOMBRE_RUBEN       = "nombre_ruben"
        const val FOTO_PAPA          = "foto_papa_path"
        const val FOTO_RUBEN         = "foto_ruben_path"
        const val PKG_PAPA           = "pkg_papa"
        const val PKG_RUBEN          = "pkg_ruben"

        // ── LEDs físicos ──────────────────────────────────────────────────
        const val LED_MODE           = "led_mode"
        const val LED_STATIC_COLOR   = "led_static_color"

        // ── Ubicación ─────────────────────────────────────────────────────
        const val UBICACION_NOM      = "ubicacion_nombre"
        const val LAT_DEFAULT        = "lat_default_f"
        const val LON_DEFAULT        = "lon_default_f"
        const val LAT_DEFAULT_STR    = "lat_default_str"
        const val LON_DEFAULT_STR    = "lon_default_str"
        const val GPS_ACTIVADO       = "gps_activado"

        // ── Display ───────────────────────────────────────────────────────
        const val UI_THEME           = "ui_theme"
        const val MODO_OSCURO        = "modo_oscuro"
        const val BRILLO_MODO        = "brillo_modo"
        const val BRILLO_VALOR       = "brillo_pantalla"
        const val PANTALLA_ON        = "pantalla_encendida"
        const val FORMATO_HORA       = "formato_hora"
        // Zona horaria forzada para el PROCESO del launcher (reloj, modo noche solar, logs).
        // Corrige el desfase de 1h del firmware (CET sin DST) sin tocar la hora del sistema.
        // Valor "system" = no forzar (usar la zona del firmware). Ver TimeZone.setDefault en App.
        const val TIMEZONE           = "timezone_override"
        const val UNIDAD_VEL         = "unidad_velocidad"
        const val UNIDAD_TEMP        = "unidad_temperatura"
        const val MOTION_MODE        = "motion_mode"
        // Interruptores por-efecto del modo CUSTOM (se usan solo si MOTION_MODE == "custom").
        const val MOTION_CUSTOM_TOUCH       = "motion_custom_touch"
        const val MOTION_CUSTOM_TRANSITIONS = "motion_custom_transitions"
        const val MOTION_CUSTOM_AMBIENT     = "motion_custom_ambient"
        const val MOTION_CUSTOM_GLOW        = "motion_custom_glow"
        const val MOTION_CUSTOM_FFT         = "motion_custom_fft"
        const val MOTION_CUSTOM_CANVAS      = "motion_custom_canvas"
        const val MOTION_CUSTOM_MAP         = "motion_custom_map"
        const val REDUCE_MOTION_WHILE_DRIVING = "reduce_motion_while_driving"

        // ── GPS ───────────────────────────────────────────────────────────
        const val GPS_INTERVALO_MS   = "gps_intervalo_ms"
        const val GPS_DISTANCIA_M    = "gps_distancia_m"
        const val VELOCIMETRO_ON     = "velocimetro_visible"
        const val DRIVER_ASSIST      = "driver_assist"
        const val LAT_CASA           = "lat_casa"
        const val LON_CASA           = "lon_casa"
        const val LAT_TRABAJO        = "lat_trabajo"
        const val LON_TRABAJO        = "lon_trabajo"
        const val MAP_STYLE_MODE     = "map_style_mode"
        const val RADAR_ON           = "radar_enabled"
        // Fusión GPS+CAN (LocationFusionEngine). Sub-flag steering: OFF hasta calibrar (Q6).
        const val MAP_FUSION_ON          = "map_fusion_enabled"
        const val MAP_FUSION_STEERING_ON = "map_fusion_steering_enabled"

        // ── Modo nocturno ─────────────────────────────────────────────────
        const val MODO_NOCHE         = "modo_noche"
        const val NOCHE_HORA_INI     = "noche_hora_inicio"
        const val NOCHE_HORA_FIN     = "noche_hora_fin"

        // ── Features ──────────────────────────────────────────────────────
        const val DASHBOARD_TIPO     = "dashboard_tipo"
        const val PERFORMANCE_TACHO_WIDGET = "performance_tacho_widget"
        const val WALLPAPER_PATH     = "wallpaper_path"
        const val SPLASH_PATH        = "splash_path"
        // Copia ajustada al framebuffer (ARGB_8888, center-crop, cap 1280x720). Fase 1.2.
        const val WALLPAPER_PREPARED_PATH = "wallpaper_prepared_path"
        const val SPLASH_PREPARED_PATH    = "splash_prepared_path"
        const val AUTO_LAUNCH_APPS   = "auto_launch_apps"
        const val AUTO_LAUNCH_APP_1  = "auto_launch_app_1"
        const val AUTO_LAUNCH_APP_2  = "auto_launch_app_2"
        const val AUTO_LAUNCH_RETURN = "auto_launch_return"
        // Boot id del arranque en que ya se hizo el auto-launch de este perfil.
        // Sobrevive a que el LMK mate el proceso; se invalida solo al reiniciar la radio.
        const val AUTO_LAUNCH_BOOT_ID = "auto_launch_boot_id"
        const val SHOW_ANDROID_WIDGET = "show_android_widget"
        const val AUTO_RETURN        = "auto_return"
        const val PKG_NAV            = "pkg_navegacion"
        const val PKG_PHONE          = "pkg_telefono"
        const val PKG_SEARCH         = "pkg_search"
        const val WIDGET_TEMP_SOURCE = "widget_temp_source"

        // ── Música ────────────────────────────────────────────────────────
        const val MUSICA_PKG_PREF       = "musica_paquete_preferido"
        const val RADIO_VISUALIZER      = "radio_visualizer"
        const val MUSICA_PERMISO_PEDIDO = "permiso_musica_pedido"
        const val NOTIF_LISTENER_PROMPTED = "notif_listener_prompted"
        const val AUTO_RESUME           = "auto_resume"
        const val SHOW_MUSIC_WIDGET     = "show_music_widget"
        const val MUSIC_PROGRESS_STYLE  = "music_progress_style"
        const val MUSIC_BACKGROUND_STYLE = "music_background_style"
        const val WAVE_MODE             = "wave_mode"
        const val ANIMATED_BG_MODE = "animated_bg_mode"
        const val GLOBAL_DYNAMIC_BACKGROUND = "global_dynamic_background"
        const val MUSIC_CANVAS_BACKGROUND = "music_canvas_background"
        const val MUSIC_CANVAS_INTENSITY = "music_canvas_intensity"
        const val VINYL_EFFECT          = "vinyl_effect"

        // ── Efectos visuales WOW (antes claves literales, audit Codex #5) ─────
        // Perfilados, como tema/movimiento/fondo dinámico: el glow es estética
        // de perfil, no global.
        const val NEON_GLOW_ON          = "neon_glow_enabled"
        const val THERMAL_GLOW_ON       = "thermal_glow_enabled"
        const val METAL_GLOW_ON         = "metal_glow_enabled"

        // ── Slots modulares ───────────────────────────────────────────────
        const val SLOT_CARD_A = "slot_card_a"
        const val SLOT_CARD_B = "slot_card_b"

        // ── Optimización (v3.5.0) ─────────────────────────────────────────
        const val RADIO_REAL_MODE    = "radio_real_mode"
        const val THERMAL_WATCHDOG_ON = "thermal_watchdog_enabled"
        const val AUTO_START_CAN_LOG = "auto_start_can_log"
        const val ANDROID_TWEAKS_STEP = "android_tweaks_step"
        const val ANDROID_TWEAKS_REVIEWED = "android_tweaks_reviewed"
        const val MEMORY_INACTIVITY = "memory_inactivity"

        // ── Telemetría Avanzada v4.0 (OBD-II / Torque) ────────────────────
        const val TELEMETRY_SOURCE    = "telemetry_source"  // "auto" | "autoai" | "icar" | "torque"
    }

    object Default {
        const val PERFIL_POR_DEFECTO = "PAPA"

        const val UI_THEME        = "Dark"
        const val MODO_OSCURO     = "dark"
        const val BRILLO_MODO     = "manual"
        const val BRILLO_VALOR    = 70
        const val FORMATO_HORA    = "24"
        // Por defecto Europe/Madrid (coche en España; ubicación por defecto "Madrid, ES"). La
        // tz de Java SÍ aplica el horario de verano (CEST UTC+2), corrigiendo la 1h del firmware.
        const val TIMEZONE        = "Europe/Madrid"
        const val UNIDAD_VEL      = "km"
        const val UNIDAD_TEMP     = "C"
        const val MOTION_MODE     = "medium"
        // Seed por defecto del CUSTOM = valores de MEDIUM (touch+transitions+ambient).
        const val MOTION_CUSTOM_TOUCH       = true
        const val MOTION_CUSTOM_TRANSITIONS = true
        const val MOTION_CUSTOM_AMBIENT     = true
        const val MOTION_CUSTOM_GLOW        = false
        const val MOTION_CUSTOM_FFT         = false
        const val MOTION_CUSTOM_CANVAS      = false
        const val MOTION_CUSTOM_MAP         = false
        const val REDUCE_MOTION_WHILE_DRIVING = false

        const val LAT_DEFAULT     = 40.4168f
        const val LON_DEFAULT     = -3.7038f
        const val LAT_DEFAULT_STR_VALUE = "40.4168"
        const val LON_DEFAULT_STR_VALUE = "-3.7038"
        const val UBICACION_NOM   = "Madrid, ES"

        // GPS a 1 Hz sin filtro de distancia: el chip GNSS emite NMEA a 1 Hz y el motor de fusión
        // + interpolación del marcador están diseñados para consumir fixes rápidos (ver
        // MapManager FIX-INTERPOLATOR-LAG). El antiguo 2000ms/10m (0.5 Hz) forzaba al
        // dead-reckoning a extrapolar huecos de 2s. El servicio de fábrica del OEM pide 5ms/1m;
        // 1 Hz es el punto seguro en el AC8257. Ver docs/reverse_engineering/gps_findings.md.
        const val GPS_INTERVALO   = 1_000L
        const val GPS_DISTANCIA   = 0f
        const val MAP_STYLE_MODE  = "auto"
        const val RADAR_ON        = true
        // OFF hasta validar en la unidad real (A/B revertible, proposal Q1)
        const val MAP_FUSION_ON          = false
        const val MAP_FUSION_STEERING_ON = false

        const val MODO_NOCHE      = "auto"
        const val NOCHE_HORA_INI  = 21
        const val NOCHE_HORA_FIN  = 7

        const val DASHBOARD_TIPO  = "classic"
        const val PERFORMANCE_TACHO_WIDGET = "tacho"
        const val PKG_NAV         = "com.google.android.apps.maps"
        const val PKG_PHONE       = "com.android.dialer"
        const val PKG_SEARCH      = "com.android.chrome"

        const val WIDGET_TEMP_SOURCE = "weather"

        const val AUTO_LAUNCH_APPS   = false
        const val AUTO_LAUNCH_APP_1  = ""
        const val AUTO_LAUNCH_APP_2  = ""
        // Modo de retorno tras auto-launch. Valores válidos: "30s" | "1m" | "never".
        // El tipo es String (modo), no Boolean (la confusión anterior en Prefs venía
        // de haberlo nombrado igual que el flag booleano AUTO_LAUNCH_APPS).
        // Default "30s": tras autoarrancar (p.ej. Spotify) el launcher vuelve al dashboard.
        // Antes era "never", pero la UI de Ajustes mostraba "30s" preseleccionado con su
        // propio default hardcodeado → el usuario creía tener 30s y en runtime no volvía
        // nunca. Unificado aquí como única fuente de verdad (lo lee también Ajustes).
        const val AUTO_LAUNCH_RETURN = "30s"

        const val RADIO_VISUALIZER  = false
        const val AUTO_RESUME       = false
        const val SHOW_MUSIC_WIDGET = true
        const val MUSIC_PROGRESS_STYLE = "line"
        const val MUSIC_BACKGROUND_STYLE = "gradient"
        const val WAVE_MODE         = "simulated"
        const val ANIMATED_BG_MODE = BG_MODE_MUSIC
        const val GLOBAL_DYNAMIC_BACKGROUND = false
        const val MUSIC_CANVAS_BACKGROUND = false
        const val MUSIC_CANVAS_INTENSITY = "medium"
        const val VINYL_EFFECT      = false

        // Glow ON por defecto (comportamiento histórico de las claves literales).
        const val NEON_GLOW_ON      = true
        const val THERMAL_GLOW_ON   = true
        const val METAL_GLOW_ON     = true

        // FIX 3: defaults faltantes — PROFILE_KEYS sin constante de respaldo
        const val WALLPAPER_PATH    = ""
        const val SPLASH_PATH       = ""
        const val WALLPAPER_PREPARED_PATH = ""
        const val SPLASH_PREPARED_PATH    = ""

        // FIX 3: PKG_PAPA / PKG_RUBEN en Key sin default declarado
        const val PKG_PAPA          = ""
        const val PKG_RUBEN         = ""

        const val LED_MODE         = "dynamic"
        const val LED_STATIC_COLOR = 0xFFFF0000.toInt()

        const val SLOT_CARD_A = "siguiente_cancion"
        const val SLOT_CARD_B = "shuffle_repeat"

        const val RADIO_REAL_MODE    = false
        const val THERMAL_WATCHDOG_ON = false
        const val AUTO_START_CAN_LOG = true
        const val MEMORY_INACTIVITY = "1h"
        const val TELEMETRY_SOURCE    = "auto"
    }

    const val BG_MODE_OFF = 0
    const val BG_MODE_THEME = 1
    const val BG_MODE_MUSIC = 2
}
