package com.ruben.launcherruby.utils

/**
 * Prefs — fuente única de verdad para todas las claves de SharedPreferences.
 *
 * TODOS los componentes de la app leen y escriben en Prefs.FILE.
 * Antes AdminActivity usaba "perfiles_prefs" y SettingsActivity/HomeActivity
 * usaban "launcher_prefs" → los datos de perfiles nunca llegaban al dashboard.
 *
 * Migración:
 *   - "perfiles_prefs" → eliminado, sustituido por Prefs.FILE
 *   - AdminActivity.companion object → eliminado, sustituido por Prefs.Key.*
 *   - "foto_papa" (clave vieja) → Prefs.Key.FOTO_PAPA = "foto_papa_path"
 *     Si el usuario tenía la foto guardada con la clave vieja, la primera vez
 *     que abra Admin no la verá, pero al guardar de nuevo quedará en la clave nueva.
 */
object Prefs {

    /** Nombre del fichero SharedPreferences compartido por toda la app. */
    const val FILE = "launcher_prefs"

    object Key {
        // ── Perfiles ──────────────────────────────────────────────────────
        const val SESION_ACTIVA     = "sesion_activa"
        const val SESION_CONFIRMADA = "sesion_confirmada"
        const val NOMBRE_PAPA       = "nombre_papa"
        const val NOMBRE_RUBEN      = "nombre_ruben"
        const val FOTO_PAPA         = "foto_papa_path"
        const val FOTO_RUBEN        = "foto_ruben_path"
        const val PKG_PAPA          = "pkg_papa"
        const val PKG_RUBEN         = "pkg_ruben"

        // ── Ubicación ─────────────────────────────────────────────────────
        const val UBICACION_NOM     = "ubicacion_nombre"
        const val LAT_DEFAULT       = "lat_default"
        const val LON_DEFAULT       = "lon_default"
        const val GPS_ACTIVADO      = "gps_activado"

        // ── Display ───────────────────────────────────────────────────────
        const val MODO_OSCURO       = "modo_oscuro"
        const val BRILLO_MODO       = "brillo_modo"
        const val BRILLO_VALOR      = "brillo_pantalla"
        const val PANTALLA_ON       = "pantalla_encendida"
        const val FORMATO_HORA      = "formato_hora"
        const val UNIDAD_VEL        = "unidad_velocidad"
        const val UNIDAD_TEMP       = "unidad_temperatura"

        // ── GPS ───────────────────────────────────────────────────────────
        const val GPS_INTERVALO_MS  = "gps_intervalo_ms"
        const val GPS_DISTANCIA_M   = "gps_distancia_m"
        const val VELOCIMETRO_ON    = "velocimetro_visible"
        const val LAT_CASA    = "lat_casa"
        const val LON_CASA    = "lon_casa"
        const val LAT_TRABAJO = "lat_trabajo"
        const val LON_TRABAJO = "lon_trabajo"

        // ── Modo nocturno ─────────────────────────────────────────────────
        const val MODO_NOCHE        = "modo_noche"
        const val NOCHE_HORA_INI    = "noche_hora_inicio"
        const val NOCHE_HORA_FIN    = "noche_hora_fin"   // ← solo una vez, aquí

        // ── Features ──────────────────────────────────────────────────────
        const val DASHBOARD_TIPO    = "dashboard_tipo"
        const val WALLPAPER_PATH    = "wallpaper_path"
        const val SPLASH_PATH       = "splash_path"

        // ── Música ────────────────────────────────────────────────────────
        const val MUSICA_PKG_PREF   = "musica_paquete_preferido"
        const val MUSICA_PERMISO_PEDIDO = "permiso_musica_pedido"
    }

    object Default {
        const val MODO_OSCURO    = "dark"
        const val BRILLO_MODO    = "manual"
        const val BRILLO_VALOR   = 70
        const val FORMATO_HORA   = "24"
        const val UNIDAD_VEL     = "km"
        const val UNIDAD_TEMP    = "C"
        const val LAT_DEFAULT    = 40.965f
        const val LON_DEFAULT    = -5.664f
        const val GPS_INTERVALO  = 2_000L
        const val GPS_DISTANCIA  = 10f
        const val MODO_NOCHE     = "auto"
        const val NOCHE_HORA_INI = 21
        const val NOCHE_HORA_FIN = 7
        const val DASHBOARD_TIPO = "classic"
        const val UBICACION_NOM  = "Salamanca, ES"
    }
}