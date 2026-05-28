package com.ruben.launcherruby.utils

/**
 * Prefs — fuente única de verdad para todas las claves de SharedPreferences.
 *
 * Reglas:
 *  - Toda clave que se lea en la app DEBE tener su Default aquí.
 *  - Las coordenadas de fallback se guardan como String para preservar
 *    precisión Double completa. Las claves Float legadas (LAT_DEFAULT / LON_DEFAULT)
 *    se mantienen para migración automática en PrefsExt.getSafeFloat().
 *  - Nadie usa literales de clave fuera de este fichero.
 */
object Prefs {

    const val FILE = "launcher_prefs"

    object Key {
        // ── Perfiles ──────────────────────────────────────────────────────
        const val SESION_ACTIVA      = "sesion_activa"
        const val SESION_CONFIRMADA  = "sesion_confirmada"
        const val NOMBRE_PAPA        = "nombre_papa"
        const val NOMBRE_RUBEN       = "nombre_ruben"
        const val FOTO_PAPA          = "foto_papa_path"
        const val FOTO_RUBEN         = "foto_ruben_path"
        const val PKG_PAPA           = "pkg_papa"
        const val PKG_RUBEN          = "pkg_ruben"

        // ── LEDs físicos ──────────────────────────────────────────────────
        const val LED_MODE           = "led_mode"          // "dynamic" | "static"
        const val LED_STATIC_COLOR   = "led_static_color"  // Int ARGB empaquetado

        // ── Ubicación ─────────────────────────────────────────────────────
        const val UBICACION_NOM      = "ubicacion_nombre"

        // Claves Float legadas — se siguen leyendo para migración automática
        // en PrefsExt.getSafeFloat(). No escribir nuevos valores aquí.
        const val LAT_DEFAULT        = "lat_default_f"
        const val LON_DEFAULT        = "lon_default_f"

        // Claves String nuevas — precisión Double completa.
        // setupGpsCoordinatesEditor() escribe y lee desde aquí.
        // FIX: estaban mal colocadas en Default — las claves van en Key.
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
        const val UNIDAD_VEL         = "unidad_velocidad"
        const val UNIDAD_TEMP        = "unidad_temperatura"

        // ── GPS ───────────────────────────────────────────────────────────
        const val GPS_INTERVALO_MS   = "gps_intervalo_ms"
        const val GPS_DISTANCIA_M    = "gps_distancia_m"
        const val VELOCIMETRO_ON     = "velocimetro_visible"
        const val DRIVER_ASSIST      = "driver_assist"
        const val LAT_CASA           = "lat_casa"
        const val LON_CASA           = "lon_casa"
        const val LAT_TRABAJO        = "lat_trabajo"
        const val LON_TRABAJO        = "lon_trabajo"
        const val MAP_STYLE_MODE     = "map_style_mode"   // "auto" | "light" | "dark"

        // ── Modo nocturno ─────────────────────────────────────────────────
        const val MODO_NOCHE         = "modo_noche"
        const val NOCHE_HORA_INI     = "noche_hora_inicio"
        const val NOCHE_HORA_FIN     = "noche_hora_fin"

        // ── Features ──────────────────────────────────────────────────────
        const val DASHBOARD_TIPO     = "dashboard_tipo"
        const val WALLPAPER_PATH     = "wallpaper_path"
        const val SPLASH_PATH        = "splash_path"
        const val AUTO_LAUNCH_RETURN = "auto_launch_return"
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
        const val AUTO_RESUME           = "auto_resume"
        const val SHOW_MUSIC_WIDGET     = "show_music_widget"
        const val WAVE_MODE             = "wave_mode"

        // ── Slots modulares del panel de música (Card dashboard) ──────────
        // Valores posibles: "siguiente_cancion" | "shuffle_repeat" | "clima" | "rpm" | "vacio"
        const val SLOT_CARD_A = "slot_card_a"
        const val SLOT_CARD_B = "slot_card_b"
    }

    object Default {
        // Display
        const val UI_THEME        = "Dark"
        const val MODO_OSCURO     = "dark"
        const val BRILLO_MODO     = "manual"
        const val BRILLO_VALOR    = 70
        const val FORMATO_HORA    = "24"
        const val UNIDAD_VEL      = "km"
        const val UNIDAD_TEMP     = "C"

        // Ubicación — valores por defecto (Salamanca)
        // LAT_DEFAULT / LON_DEFAULT se mantienen para PrefsExt.getSafeFloat() legado
        const val LAT_DEFAULT     = 40.965f
        const val LON_DEFAULT     = -5.664f
        // Strings para setupGpsCoordinatesEditor() — misma precisión, formato Double
        // FIX: estos son VALORES por defecto, no claves. Correcto en Default.
        const val LAT_DEFAULT_STR_VALUE = "40.965"
        const val LON_DEFAULT_STR_VALUE = "-5.664"
        const val UBICACION_NOM   = "Salamanca, ES"

        // GPS
        const val GPS_INTERVALO   = 2_000L
        const val GPS_DISTANCIA   = 10f
        const val MAP_STYLE_MODE  = "auto"

        // Modo nocturno
        const val MODO_NOCHE      = "auto"
        const val NOCHE_HORA_INI  = 21
        const val NOCHE_HORA_FIN  = 7

        // Features
        const val DASHBOARD_TIPO  = "classic"
        const val PKG_NAV         = "com.google.android.apps.maps"
        const val PKG_PHONE       = "com.android.dialer"
        const val PKG_SEARCH      = "com.android.chrome"

        // Widget temperatura
        const val WIDGET_TEMP_SOURCE = "weather"

        // Música
        const val RADIO_VISUALIZER  = false
        const val AUTO_RESUME       = false
        const val SHOW_MUSIC_WIDGET = true
        const val WAVE_MODE         = "simulated"

        // LEDs físicos
        const val LED_MODE         = "dynamic"
        const val LED_STATIC_COLOR = 0xFFFF0000.toInt()

        // Slots modulares
        const val SLOT_CARD_A = "siguiente_cancion"
        const val SLOT_CARD_B = "shuffle_repeat"
    }
}