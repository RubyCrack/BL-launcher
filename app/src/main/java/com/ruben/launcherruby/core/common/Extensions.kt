package com.ruben.launcherruby.core.common

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.content.SharedPreferences
import android.view.View

// ═══════════════════════════════════════════════════════════════════════════
// Extensions.kt — BlackBird Launcher
//
// FIX GLOBAL: getSafeString y getSafeFloat estaban definidos localmente en
// SettingsActivity y en algunos casos directamente ausentes.
//
// Centralizar aquí elimina duplicación, garantiza comportamiento defensivo
// uniforme en todos los puntos de acceso a prefs, y evita que futuras
// Activities definan su propia versión inconsistente.
// ═══════════════════════════════════════════════════════════════════════════

/**
 * Lee un String de SharedPreferences de forma defensiva.
 * Captura ClassCastException provocada por migraciones de tipo.
 */
fun SharedPreferences.getSafeString(key: String, default: String): String =
    try {
        getString(key, default) ?: default
    } catch (_: Exception) {
        default
    }

/**
 * Lee un Float de SharedPreferences de forma defensiva.
 * Intenta recuperar el valor si fue escrito como String anteriormente.
 */
fun SharedPreferences.getSafeFloat(key: String, default: Float): Float =
    try {
        getFloat(key, default)
    } catch (_: Exception) {
        try {
            getString(key, null)?.toFloat() ?: default
        } catch (_: Exception) {
            default
        }
    }

/**
 * Lee un Int de SharedPreferences de forma defensiva.
 */
fun SharedPreferences.getSafeInt(key: String, default: Int): Int =
    try {
        getInt(key, default)
    } catch (_: Exception) {
        try {
            getString(key, null)?.toInt() ?: default
        } catch (_: Exception) {
            default
        }
    }

/**
 * Lee una coordenada manteniendo compatibilidad con versiones que guardaron
 * String y versiones que guardaron Float.
 */
fun SharedPreferences.getSafeCoordinate(
    floatKey: String,
    stringKey: String,
    default: Float
): Double {
    try {
        getString(stringKey, null)?.toDoubleOrNull()?.let { return it }
    } catch (_: Exception) {
        // La clave pudo existir como otro tipo en versiones anteriores.
    }
    return getSafeFloat(floatKey, default).toDouble()
}

/**
 * Escribe coordenadas en formato Float legacy y String preciso.
 */
fun SharedPreferences.Editor.putCoordinate(
    floatKey: String,
    stringKey: String,
    value: Double
): SharedPreferences.Editor {
    putFloat(floatKey, value.toFloat())
    putString(stringKey, value.toString())
    return this
}

/**
 * Oculta las barras del sistema (status bar + navigation bar).
 * API 28 compatible.
 */
@Suppress("DEPRECATION")
fun android.view.Window.ocultarBarrasSistema() {
    decorView.systemUiVisibility = (
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_FULLSCREEN
    )
}
