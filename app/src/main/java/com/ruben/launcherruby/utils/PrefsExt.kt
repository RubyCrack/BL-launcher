package com.ruben.launcherruby.utils

import android.content.SharedPreferences

// ── Lectura segura de String ──────────────────────────────────────────────────
fun SharedPreferences.getSafeString(key: String, default: String): String =
    try { getString(key, default) ?: default } catch (_: Exception) { default }

// ── Lectura segura de Float (coordenadas, brillo, etc.) ──────────────────────
// Las coordenadas ya se guardan como Float desde Prefs v2.
// Si algún dispositivo tiene la clave legada como String, hace la migración automática.
fun SharedPreferences.getSafeFloat(key: String, default: Float): Float {
    return try {
        getFloat(key, default)
    } catch (_: ClassCastException) {
        // Clave legada guardada como String — migrar en caliente
        val legacyStr = try { getString(key, null) } catch (_: Exception) { null }
        val migrated = legacyStr?.toFloatOrNull() ?: default
        edit().putFloat(key, migrated).apply()
        migrated
    } catch (_: Exception) {
        default
    }
}

// ── Lectura segura de Boolean ─────────────────────────────────────────────────
fun SharedPreferences.getSafeBool(key: String, default: Boolean): Boolean =
    try { getBoolean(key, default) } catch (_: Exception) { default }

// ── Lectura segura de Int ─────────────────────────────────────────────────────
fun SharedPreferences.getSafeInt(key: String, default: Int): Int =
    try { getInt(key, default) } catch (_: Exception) { default }