package com.ruben.launcherruby.core.prefs

import com.ruben.launcherruby.core.prefs.getSafeCoordinate
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.prefs.putCoordinate
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.GuardedBy
import androidx.annotation.WorkerThread
import androidx.core.content.edit

class ProfilePrefsManager(context: Context) {

    private val appContext = context.applicationContext
    private val globalPrefs: SharedPreferences =
        appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val lock = Any()
    private val profileWriteLock = Any()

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

    @WorkerThread
    fun setActiveProfile(profileId: String) {
        val normalized = normalizeProfile(profileId)
        synchronized(profileWriteLock) {
            val targetPrefs = appContext.getSharedPreferences(profilePrefsFile(normalized), Context.MODE_PRIVATE)
            globalPrefs.edit(commit = true) {
                putString(Prefs.Key.PERFIL_ACTIVO, normalized)
            }
            synchronized(lock) {
                currentProfile = normalized
                activeProfilePrefs = targetPrefs
            }
            com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics.invalidateStaticCache()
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

    /** Persiste una marca cuyo valor debe sobrevivir a la muerte inmediata del proceso. */
    @WorkerThread
    fun putStringSync(key: String, value: String, profileId: String? = null): Boolean {
        val targetPrefs = if (profileId != null && isProfileKey(key)) {
            appContext.getSharedPreferences(profilePrefsFile(normalizeProfile(profileId)), Context.MODE_PRIVATE)
        } else {
            prefsForKey(key)
        }
        return targetPrefs.edit().putString(key, value).commit()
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
        const val PROFILE_NONE  = "NONE"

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

// El ámbito (perfilado vs global) vive ahora en PrefsScope como fuente única de verdad,
// verificada por reflexión en PrefsScopeTest. Antes era un Set local desconectado de la
// declaración de la clave: cada clave perfilada nueva que se olvidaba registrar reabría la
// "trampa global/perfilado" (se escribía con profilePrefs pero se leía del store global).
private fun isProfileKey(key: String): Boolean = PrefsScope.isProfile(key)
