package com.ruben.launcherruby.core.prefs

import android.content.SharedPreferences

fun SharedPreferences.getSafeString(key: String, default: String): String =
    try {
        getString(key, default) ?: default
    } catch (_: Exception) {
        default
    }

fun SharedPreferences.getSafeNullableString(key: String): String? =
    try {
        getString(key, null)
    } catch (_: ClassCastException) {
        null
    }

fun SharedPreferences.getSafeBoolean(key: String, default: Boolean): Boolean =
    try {
        getBoolean(key, default)
    } catch (_: ClassCastException) {
        default
    }

fun SharedPreferences.getSafeInt(key: String, default: Int): Int =
    try {
        getInt(key, default)
    } catch (_: ClassCastException) {
        default
    }

fun SharedPreferences.getSafeLong(key: String, default: Long): Long =
    try {
        getLong(key, default)
    } catch (_: ClassCastException) {
        default
    }

fun SharedPreferences.getSafeFloat(key: String, default: Float): Float =
    try {
        getFloat(key, default).takeIf(Float::isFinite) ?: default
    } catch (_: Exception) {
        try {
            getString(key, null)?.toFloat()?.takeIf(Float::isFinite) ?: default
        } catch (_: Exception) {
            default
        }
    }

internal fun SharedPreferences.getSafeCoordinate(
    floatKey: String,
    stringKey: String,
    default: Float
): Double {
    try {
        getString(stringKey, null)?.toDoubleOrNull()?.takeIf(Double::isFinite)?.let { return it }
    } catch (_: Exception) {
        // The key may have been stored with a different type by an older version.
    }
    return getSafeFloat(floatKey, default).toDouble()
}

internal fun SharedPreferences.Editor.putCoordinate(
    floatKey: String,
    stringKey: String,
    value: Double
): SharedPreferences.Editor {
    if (!value.isFinite()) return this
    putFloat(floatKey, value.toFloat())
    putString(stringKey, value.toString())
    return this
}
