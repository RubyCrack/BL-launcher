package com.ruben.launcherruby.core.prefs

import android.content.SharedPreferences

fun SharedPreferences.getSafeString(key: String, default: String): String =
    try {
        getString(key, default) ?: default
    } catch (_: Exception) {
        default
    }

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

fun SharedPreferences.getSafeCoordinate(
    floatKey: String,
    stringKey: String,
    default: Float
): Double {
    try {
        getString(stringKey, null)?.toDoubleOrNull()?.let { return it }
    } catch (_: Exception) {
        // The key may have been stored with a different type by an older version.
    }
    return getSafeFloat(floatKey, default).toDouble()
}

fun SharedPreferences.Editor.putCoordinate(
    floatKey: String,
    stringKey: String,
    value: Double
): SharedPreferences.Editor {
    putFloat(floatKey, value.toFloat())
    putString(stringKey, value.toString())
    return this
}
