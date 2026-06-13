package com.ruben.launcherruby.core.prefs

import com.ruben.launcherruby.core.common.getSafeCoordinate
import com.ruben.launcherruby.core.common.getSafeString
import com.ruben.launcherruby.core.common.putCoordinate
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.GuardedBy
import androidx.core.content.edit

class ProfilePrefsManager(context: Context) {

    private val appContext = context.applicationContext
    private val globalPrefs: SharedPreferences =
        appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val lock = Any()

    private var currentProfile: String =
        normalizeProfile(globalPrefs.getString(Prefs.Key.PERFIL_ACTIVO, null))
    private var activeProfilePrefs: SharedPreferences =
        appContext.getSharedPreferences(profilePrefsFile(currentProfile), Context.MODE_PRIVATE)

    // FIX 1: refreshActiveProfileLocked() solo se llama aquí (acceso externo poco frecuente).
    // Los getters internos usan currentProfile directamente — ya es correcto tras setActiveProfile().
    val activeProfile: String
        get() = synchronized(lock) {
            syncFromDiskIfChangedLocked()
            currentProfile
        }

    fun setActiveProfile(profileId: String) {
        val normalized = normalizeProfile(profileId)
        synchronized(lock) {
            if (normalized != currentProfile) {
                currentProfile = normalized
                activeProfilePrefs = appContext.getSharedPreferences(profilePrefsFile(normalized), Context.MODE_PRIVATE)
                com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics.invalidateStaticCache()
            }
        }
        globalPrefs.edit(commit = true) {
            putString(Prefs.Key.PERFIL_ACTIVO, normalized)
        }
    }

    // FIX 1: sin refreshActiveProfileLocked() — currentProfile es autoritativo.
    fun getString(key: String, default: String): String =
        if (!isProfileKey(key)) {
            globalPrefs.getSafeString(key, default)
        } else {
            synchronized(lock) {
                if (activeProfilePrefs.contains(key)) {
                    activeProfilePrefs.getSafeString(key, default)
                } else {
                    globalPrefs.getSafeString(key, default)
                }
            }
        }

    fun getNullableString(key: String): String? =
        if (!isProfileKey(key)) {
            globalPrefs.getString(key, null)
        } else {
            synchronized(lock) {
                if (activeProfilePrefs.contains(key)) {
                    activeProfilePrefs.getString(key, null)?.takeIf { it.isNotEmpty() }
                } else {
                    globalPrefs.getString(key, null)
                }
            }
        }

    fun getBoolean(key: String, default: Boolean): Boolean =
        if (!isProfileKey(key)) {
            globalPrefs.getBoolean(key, default)
        } else {
            synchronized(lock) {
                if (activeProfilePrefs.contains(key)) {
                    activeProfilePrefs.getBoolean(key, default)
                } else {
                    globalPrefs.getBoolean(key, default)
                }
            }
        }

    fun getCoordinate(floatKey: String, stringKey: String, default: Float): Double =
        if (!isProfileKey(floatKey) && !isProfileKey(stringKey)) {
            globalPrefs.getSafeCoordinate(floatKey, stringKey, default)
        } else {
            synchronized(lock) {
                if (activeProfilePrefs.contains(stringKey) || activeProfilePrefs.contains(floatKey)) {
                    activeProfilePrefs.getSafeCoordinate(floatKey, stringKey, default)
                } else {
                    globalPrefs.getSafeCoordinate(floatKey, stringKey, default)
                }
            }
        }

    fun getInt(key: String, default: Int): Int =
        if (!isProfileKey(key)) {
            globalPrefs.getInt(key, default)
        } else synchronized(lock) {
            if (activeProfilePrefs.contains(key)) activeProfilePrefs.getInt(key, default)
            else globalPrefs.getInt(key, default)
        }

    fun getLong(key: String, default: Long): Long =
        if (!isProfileKey(key)) {
            globalPrefs.getLong(key, default)
        } else synchronized(lock) {
            if (activeProfilePrefs.contains(key)) activeProfilePrefs.getLong(key, default)
            else globalPrefs.getLong(key, default)
        }

    fun putString(key: String, value: String) {
        prefsForKey(key).edit { putString(key, value) }
    }

    fun putBoolean(key: String, value: Boolean) {
        prefsForKey(key).edit { putBoolean(key, value) }
    }

    fun putInt(key: String, value: Int) {
        prefsForKey(key).edit { putInt(key, value) }
    }

    fun putLong(key: String, value: Long) {
        prefsForKey(key).edit { putLong(key, value) }
    }

    fun putCoordinate(floatKey: String, stringKey: String, value: Double) {
        if (isProfileKey(floatKey) || isProfileKey(stringKey)) {
            synchronized(lock) {
                activeProfilePrefs.edit { putCoordinate(floatKey, stringKey, value) }
            }
        } else {
            globalPrefs.edit { putCoordinate(floatKey, stringKey, value) }
        }
    }

    // FIX: remove() elimina clave real en lugar de escribir string vacío.
    // Bug anterior: putString(key, "") dejaba contains(key)==true → fallback a globalPrefs nunca ejecutaba.
    fun remove(key: String) {
        prefsForKey(key).edit { remove(key) }
    }

    fun clearAllProfiles() {
        // FIX 2: PROFILES es List inmutable — for-each funciona igual
        for (profileId in PROFILES) {
            appContext.getSharedPreferences(profilePrefsFile(profileId), Context.MODE_PRIVATE)
                .edit(commit = true) { clear() }
        }
    }

    private fun prefsForKey(key: String): SharedPreferences =
        if (isProfileKey(key)) {
            synchronized(lock) { activeProfilePrefs }
        } else {
            globalPrefs
        }

    // FIX 1: solo llamada desde activeProfile getter (ruta fría).
    // Detecta cambios externos al manager (edge case real: proceso externo modifica globalPrefs).
    @GuardedBy("lock")
    private fun syncFromDiskIfChangedLocked() {
        val normalized = normalizeProfile(globalPrefs.getString(Prefs.Key.PERFIL_ACTIVO, null))
        if (normalized == currentProfile) return
        currentProfile = normalized
        activeProfilePrefs = appContext.getSharedPreferences(profilePrefsFile(normalized), Context.MODE_PRIVATE)
    }

    companion object {
        const val PROFILE_PAPA  = "PAPA"
        const val PROFILE_RUBEN = "RUBEN"

        // FIX 2: array mutable → List inmutable. Antes: PROFILES[0] = "X" era posible.
        val PROFILES: List<String> = listOf(PROFILE_PAPA, PROFILE_RUBEN)
    }
}

private fun normalizeProfile(profileId: String?): String =
    when (profileId?.uppercase()) {
        ProfilePrefsManager.PROFILE_RUBEN -> ProfilePrefsManager.PROFILE_RUBEN
        else -> ProfilePrefsManager.PROFILE_PAPA
    }

private fun profilePrefsFile(profileId: String): String =
    "${Prefs.FILE}_profile_${profileId.lowercase()}"

private fun isProfileKey(key: String): Boolean =
    key in PROFILE_KEYS

private val PROFILE_KEYS = setOf(
    Prefs.Key.UI_THEME,
    Prefs.Key.FORMATO_HORA,
    Prefs.Key.UNIDAD_VEL,
    Prefs.Key.UNIDAD_TEMP,
    Prefs.Key.MOTION_MODE,
    Prefs.Key.MOTION_CUSTOM_TOUCH,
    Prefs.Key.MOTION_CUSTOM_TRANSITIONS,
    Prefs.Key.MOTION_CUSTOM_AMBIENT,
    Prefs.Key.MOTION_CUSTOM_GLOW,
    Prefs.Key.MOTION_CUSTOM_FFT,
    Prefs.Key.MOTION_CUSTOM_CANVAS,
    Prefs.Key.MOTION_CUSTOM_MAP,
    Prefs.Key.REDUCE_MOTION_WHILE_DRIVING,
    Prefs.Key.MODO_NOCHE,
    Prefs.Key.MAP_STYLE_MODE,
    Prefs.Key.DASHBOARD_TIPO,
    Prefs.Key.WALLPAPER_PATH,
    Prefs.Key.SPLASH_PATH,
    Prefs.Key.SHOW_MUSIC_WIDGET,
    Prefs.Key.WAVE_MODE,
    Prefs.Key.DYNAMIC_ALBUM_BACKGROUND,
    Prefs.Key.MUSIC_CANVAS_BACKGROUND,
    Prefs.Key.MUSIC_CANVAS_INTENSITY,
    Prefs.Key.VINYL_EFFECT,
    Prefs.Key.SLOT_CARD_A,
    Prefs.Key.SLOT_CARD_B,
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
    Prefs.Key.MUSIC_PROGRESS_STYLE,
    // Fusión GPS+CAN: comportamiento de mapa/conducción por perfil, como MAP_STYLE_MODE.
    // El sub-flag de steering acompaña al principal para evitar la misma trampa
    // global/perfilado cuando P2-G6 lo consuma.
    Prefs.Key.MAP_FUSION_ON,
    Prefs.Key.MAP_FUSION_STEERING_ON,
    // Glow WOW perfilado (audit Codex #5): se escribía con profilePrefs pero se
    // leía desde el store global en HomeActivity. Al perfilarlo, ambos lados
    // deben pasar por profilePrefs o reaparece la trampa global/perfilado.
    Prefs.Key.NEON_GLOW_ON,
    Prefs.Key.THERMAL_GLOW_ON,
    Prefs.Key.METAL_GLOW_ON
)
