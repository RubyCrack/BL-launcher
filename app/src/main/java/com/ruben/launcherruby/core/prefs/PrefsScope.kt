package com.ruben.launcherruby.core.prefs

/**
 * Fuente única de verdad del ÁMBITO (perfilado vs global) de cada clave de preferencias.
 *
 * Por qué existe: la "trampa global/perfilado" reaparecía cada vez que se añadía una clave
 * que debía ser por-perfil pero se olvidaba registrarla → se escribía con `profilePrefs`
 * pero se leía del store global (audit Codex #5: NEON_GLOW_ON, MAP_FUSION_ON…). El ámbito
 * vivía suelto en un `Set` dentro de [ProfilePrefsManager], desconectado de la declaración
 * de la clave, así que era invisible olvidarlo.
 *
 * Contrato: TODA clave de [Prefs.Key] debe estar EXACTAMENTE en uno de [PROFILED] o [GLOBAL].
 * `PrefsScopeTest` lo verifica por reflexión: si añades una clave nueva y no la clasificas,
 * el build falla en vez de fallar en silencio en la radio. No derivamos GLOBAL como
 * "resto de claves no perfiladas" a propósito — eso reintroduciría justo el olvido silencioso.
 *
 * Esto NO cambia el comportamiento en runtime: [isProfile] devuelve lo mismo que el antiguo
 * `key in PROFILE_KEYS`. Es el primer paso hacia un registro tipado `Setting<T>` que una
 * clave+default+ámbito en una sola declaración.
 */
object PrefsScope {

    /** Claves por-perfil (PAPA/RUBEN tienen su propio valor; sin valor → fallback global). */
    val PROFILED: Set<String> = setOf(
        Prefs.Key.UI_THEME,
        Prefs.Key.MODO_OSCURO,
        Prefs.Key.FORMATO_HORA,
        Prefs.Key.UNIDAD_VEL,
        Prefs.Key.UNIDAD_TEMP,
        Prefs.Key.MOTION_MODE,
        Prefs.Key.MOTION_CUSTOM_TOUCH,
        Prefs.Key.MOTION_CUSTOM_TRANSITIONS,
        Prefs.Key.MOTION_CUSTOM_AMBIENT,
        Prefs.Key.MOTION_CUSTOM_CANVAS,
        Prefs.Key.MOTION_CUSTOM_MAP,
        Prefs.Key.REDUCE_MOTION_WHILE_DRIVING,
        Prefs.Key.MODO_NOCHE,
        Prefs.Key.MAP_STYLE_MODE,
        Prefs.Key.CARD_MAP_ENABLED,
        Prefs.Key.CARD_FREEFORM_MAP_ENABLED,
        Prefs.Key.MAP_DYNAMIC_ZOOM,
        Prefs.Key.DASHBOARD_TIPO,
        Prefs.Key.CLASSIC_MINIMAL,
        Prefs.Key.CARD_MINIMAL,
        Prefs.Key.PERFORMANCE_MINIMAL,
        Prefs.Key.PERFORMANCE_TACHO_WIDGET,
        Prefs.Key.WALLPAPER_PATH,
        Prefs.Key.WALLPAPER_PREPARED_PATH,
        Prefs.Key.SHOW_MUSIC_WIDGET,
        Prefs.Key.WAVE_MODE,
        Prefs.Key.ANIMATED_BG_MODE,
        Prefs.Key.GLOBAL_DYNAMIC_BACKGROUND,
        Prefs.Key.MUSIC_CANVAS_BACKGROUND,
        Prefs.Key.MUSIC_CANVAS_INTENSITY,
        Prefs.Key.MUSIC_BACKGROUND_STYLE,
        Prefs.Key.VINYL_EFFECT,
        Prefs.Key.LAT_DEFAULT,
        Prefs.Key.LON_DEFAULT,
        Prefs.Key.LAT_DEFAULT_STR,
        Prefs.Key.LON_DEFAULT_STR,
        Prefs.Key.PKG_NAV,
        Prefs.Key.MUSICA_PKG_PREF,
        Prefs.Key.TELEMETRY_SOURCE,
        Prefs.Key.AUTO_LAUNCH_APPS,
        Prefs.Key.AUTO_LAUNCH_APP_1,
        Prefs.Key.AUTO_LAUNCH_APP_2,
        Prefs.Key.AUTO_LAUNCH_RETURN,
        Prefs.Key.AUTO_LAUNCH_BOOT_ID,
        Prefs.Key.MUSIC_PROGRESS_STYLE,
        // Fusión GPS+CAN: comportamiento de mapa/conducción por perfil, como MAP_STYLE_MODE.
        Prefs.Key.MAP_FUSION_ON,
        Prefs.Key.MAP_FUSION_STEERING_ON,
        // Glow WOW perfilado (audit Codex #5): estética de perfil, no global.
        Prefs.Key.NEON_GLOW_ON,
        Prefs.Key.THERMAL_GLOW_ON,
        Prefs.Key.METAL_GLOW_ON
    )

    /**
     * Claves globales (compartidas por todos los perfiles): identidad/selección de perfil,
     * hardware (LEDs), estado de dispositivo, flags de permisos ya concedidos y ajustes que
     * por diseño NO se separan por perfil. Listado explícito a propósito: ver doc de clase.
     */
    val GLOBAL: Set<String> = setOf(
        // Perfiles e identidad
        Prefs.Key.SESION_ACTIVA,
        Prefs.Key.SESION_CONFIRMADA,
        Prefs.Key.SESION_BOOT_ID,
        Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1,
        Prefs.Key.LEGAL_NOTICE_UPGRADE_SKIPPED_V1,
        Prefs.Key.PERFIL_ACTIVO,
        Prefs.Key.PERFIL_POR_DEFECTO,
        Prefs.Key.NOMBRE_PAPA,
        Prefs.Key.NOMBRE_RUBEN,
        Prefs.Key.FOTO_PAPA,
        Prefs.Key.FOTO_RUBEN,
        Prefs.Key.PKG_PAPA,
        Prefs.Key.PKG_RUBEN,
        // LEDs físicos (hardware compartido)
        Prefs.Key.LED_MODE,
        Prefs.Key.LED_STATIC_COLOR,
        // Ubicación / GPS de dispositivo
        Prefs.Key.UBICACION_NOM,
        Prefs.Key.GPS_ACTIVADO,
        Prefs.Key.GPS_INTERVALO_MS,
        Prefs.Key.GPS_DISTANCIA_M,
        Prefs.Key.VELOCIMETRO_ON,
        Prefs.Key.LAT_CASA,
        Prefs.Key.LON_CASA,
        Prefs.Key.LAT_TRABAJO,
        Prefs.Key.LON_TRABAJO,
        Prefs.Key.RADAR_ON,
        // Display de dispositivo
        Prefs.Key.BRILLO_MODO,
        Prefs.Key.BRILLO_VALOR,
        Prefs.Key.PANTALLA_ON,
        Prefs.Key.TIMEZONE,
        Prefs.Key.GRAPHICS_QUALITY,
        // Modo nocturno (horario del dispositivo)
        Prefs.Key.NOCHE_HORA_INI,
        Prefs.Key.NOCHE_HORA_FIN,
        // Features globales
        Prefs.Key.SHOW_ANDROID_WIDGET,
        Prefs.Key.AUTO_RETURN,
        Prefs.Key.PKG_PHONE,
        Prefs.Key.PKG_SEARCH,
        Prefs.Key.WIDGET_TEMP_SOURCE,
        // Música global / flags de permiso ya concedidos
        Prefs.Key.RADIO_VISUALIZER,
        Prefs.Key.MUSICA_PERMISO_PEDIDO,
        Prefs.Key.NOTIF_LISTENER_PROMPTED,
        Prefs.Key.AUTO_RESUME,
        // Optimización / sistema
        Prefs.Key.RADIO_REAL_MODE,
        Prefs.Key.THERMAL_WATCHDOG_ON,
        Prefs.Key.AUTO_START_CAN_LOG,
        Prefs.Key.OBD_ENABLED,
        Prefs.Key.OBD_DASHBOARD_ADAPTER,
        Prefs.Key.FUEL_AVERAGE_HISTORY,
        Prefs.Key.MEMORY_INACTIVITY,
        Prefs.Key.OTA_CHANNEL,
        Prefs.Key.OTA_PREPARE_ON_START,
        Prefs.Key.ANDROID_TWEAKS_STEP,
        Prefs.Key.ANDROID_TWEAKS_REVIEWED,
        Prefs.Key.ANDROID_TWEAKS_SKIPPED
    )

    /** ¿La clave guarda un valor distinto por perfil? Equivale al antiguo `key in PROFILE_KEYS`. */
    fun isProfile(key: String): Boolean = key in PROFILED

    /** Todas las claves clasificadas. `PrefsScopeTest` exige que sea == al universo de Prefs.Key. */
    val ALL: Set<String> = PROFILED + GLOBAL
}
