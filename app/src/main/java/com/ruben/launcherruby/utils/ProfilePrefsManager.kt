package com.ruben.launcherruby.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

class ProfilePrefsManager(context: Context) {

    private val appContext = context.applicationContext
    private val globalPrefs: SharedPreferences =
        appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    fun getActiveProfile(): String =
        normalizeProfile(globalPrefs.getString(Prefs.Key.PERFIL_ACTIVO, null))

    fun setActiveProfile(profileId: String) {
        globalPrefs.edit {
            putString(Prefs.Key.PERFIL_ACTIVO, normalizeProfile(profileId))
        }
    }

    fun getString(key: String, default: String): String {
        if (!isProfileKey(key)) return globalPrefs.getSafeString(key, default)
        val profilePrefs = prefsForActiveProfile()
        if (profilePrefs.contains(key)) return profilePrefs.getSafeString(key, default)
        val fallback = globalPrefs.getSafeString(key, default)
        profilePrefs.edit { putString(key, fallback) }
        return fallback
    }

    fun getNullableString(key: String): String? {
        if (!isProfileKey(key)) return globalPrefs.getString(key, null)
        val profilePrefs = prefsForActiveProfile()
        if (profilePrefs.contains(key)) return profilePrefs.getString(key, null)?.takeIf { it.isNotEmpty() }
        val fallback = globalPrefs.getString(key, null)
        if (fallback != null) profilePrefs.edit { putString(key, fallback) }
        return fallback
    }

    fun getBoolean(key: String, default: Boolean): Boolean {
        if (!isProfileKey(key)) return globalPrefs.getBoolean(key, default)
        val profilePrefs = prefsForActiveProfile()
        if (profilePrefs.contains(key)) return profilePrefs.getBoolean(key, default)
        val fallback = globalPrefs.getBoolean(key, default)
        profilePrefs.edit { putBoolean(key, fallback) }
        return fallback
    }

    fun getCoordinate(floatKey: String, stringKey: String, default: Float): Double {
        if (!isProfileKey(floatKey) && !isProfileKey(stringKey)) {
            return globalPrefs.getSafeCoordinate(floatKey, stringKey, default)
        }

        val profilePrefs = prefsForActiveProfile()
        if (profilePrefs.contains(stringKey) || profilePrefs.contains(floatKey)) {
            return profilePrefs.getSafeCoordinate(floatKey, stringKey, default)
        }

        val fallback = globalPrefs.getSafeCoordinate(floatKey, stringKey, default)
        profilePrefs.edit { putCoordinate(floatKey, stringKey, fallback) }
        return fallback
    }

    fun putString(key: String, value: String) {
        prefsForKey(key).edit { putString(key, value) }
    }

    fun putBoolean(key: String, value: Boolean) {
        prefsForKey(key).edit { putBoolean(key, value) }
    }

    fun putCoordinate(floatKey: String, stringKey: String, value: Double) {
        if (isProfileKey(floatKey) || isProfileKey(stringKey)) {
            prefsForActiveProfile().edit { putCoordinate(floatKey, stringKey, value) }
        } else {
            globalPrefs.edit { putCoordinate(floatKey, stringKey, value) }
        }
    }

    fun remove(key: String) {
        if (isProfileKey(key)) {
            prefsForActiveProfile().edit { putString(key, "") }
        } else {
            globalPrefs.edit { remove(key) }
        }
    }

    private fun prefsForKey(key: String): SharedPreferences =
        if (isProfileKey(key)) prefsForActiveProfile() else globalPrefs

    private fun prefsForActiveProfile(): SharedPreferences =
        appContext.getSharedPreferences(profilePrefsFile(getActiveProfile()), Context.MODE_PRIVATE)

    private fun normalizeProfile(profileId: String?): String =
        when (profileId?.uppercase()) {
            PROFILE_RUBEN -> PROFILE_RUBEN
            else -> PROFILE_PAPA
        }

    private fun profilePrefsFile(profileId: String): String =
        "${Prefs.FILE}_profile_${profileId.lowercase()}"

    private fun isProfileKey(key: String): Boolean = key in PROFILE_KEYS

    companion object {
        const val PROFILE_PAPA = "PAPA"
        const val PROFILE_RUBEN = "RUBEN"

        private val PROFILE_KEYS = setOf(
            Prefs.Key.UI_THEME,
            Prefs.Key.FORMATO_HORA,
            Prefs.Key.UNIDAD_VEL,
            Prefs.Key.UNIDAD_TEMP,
            Prefs.Key.MODO_NOCHE,
            Prefs.Key.MAP_STYLE_MODE,
            Prefs.Key.DASHBOARD_TIPO,
            Prefs.Key.WALLPAPER_PATH,
            Prefs.Key.SPLASH_PATH,
            Prefs.Key.SHOW_MUSIC_WIDGET,
            Prefs.Key.WAVE_MODE,
            Prefs.Key.SLOT_CARD_A,
            Prefs.Key.SLOT_CARD_B,
            Prefs.Key.LAT_DEFAULT,
            Prefs.Key.LON_DEFAULT,
            Prefs.Key.LAT_DEFAULT_STR,
            Prefs.Key.LON_DEFAULT_STR,
            Prefs.Key.PKG_NAV,
            Prefs.Key.MUSICA_PKG_PREF,
            Prefs.Key.AUTO_LAUNCH_APPS,
            Prefs.Key.AUTO_LAUNCH_RETURN
        )
    }
}
