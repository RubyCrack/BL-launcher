package com.ruben.launcherruby.core.prefs

import com.ruben.launcherruby.core.prefs.getSafeCoordinate
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.prefs.putCoordinate
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import java.io.File
import java.io.IOException

class ProfilePrefsManager(context: Context) {

    private val appContext = context.applicationContext
    private val globalPrefs: SharedPreferences =
        appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val activeProfilePrefs: SharedPreferences
        get() = profilePreferences(activeProfile)

    val activeProfile: String
        get() = normalizeProfile(globalPrefs.getString(Prefs.Key.PERFIL_ACTIVO, null))

    @WorkerThread
    fun setActiveProfile(profileId: String): Boolean {
        val normalized = normalizeProfile(profileId)
        return synchronized(lock) {
            if (globalPrefs.replaceStringsSync(mapOf(Prefs.Key.PERFIL_ACTIVO to normalized)) == null) {
                return@synchronized false
            }
            com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics.invalidateStaticCache()
            true
        }
    }

    /** A null selection clears the session while retaining the last active profile. */
    @WorkerThread
    fun setActiveProfileAndSession(profileId: String?, bootId: String?): Boolean = synchronized(lock) {
        val previousProfile = globalPrefs.getString(Prefs.Key.PERFIL_ACTIVO, null)
        val previousSession = globalPrefs.getString(Prefs.Key.SESION_ACTIVA, null)
        val previousConfirmation = if (globalPrefs.contains(Prefs.Key.SESION_CONFIRMADA))
            globalPrefs.getBoolean(Prefs.Key.SESION_CONFIRMADA, false) else null
        val previousBoot = globalPrefs.getString(Prefs.Key.SESION_BOOT_ID, null)
        fun write(active: String?, session: String?, confirmed: Boolean?, boot: String?): Boolean =
            globalPrefs.edit().apply {
                putString(Prefs.Key.PERFIL_ACTIVO, active)
                putString(Prefs.Key.SESION_ACTIVA, session)
                if (confirmed == null) remove(Prefs.Key.SESION_CONFIRMADA)
                else putBoolean(Prefs.Key.SESION_CONFIRMADA, confirmed)
                putString(Prefs.Key.SESION_BOOT_ID, boot)
            }.commit()
        val selected = profileId?.let(::normalizeProfile)
        if (!write(selected ?: previousProfile, selected, selected?.let { true }, bootId.takeIf { selected != null })) {
            // A failed commit can still update memory; restore the complete selection together.
            write(previousProfile, previousSession, previousConfirmation, previousBoot)
            return@synchronized false
        }
        com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics.invalidateStaticCache()
        true
    }

    fun getString(key: String, default: String): String = readPrefs(key).getSafeString(key, default)

    fun getNullableString(key: String): String? = getNullableString(key, profileId = null)

    internal fun getNullableString(key: String, profileId: String?): String? {
        val source = readPrefs(key, profileId)
        val value = source.getString(key, null)
        return if (source === globalPrefs) value else value?.takeIf { it.isNotEmpty() }
    }

    fun getBoolean(key: String, default: Boolean): Boolean = readPrefs(key).getBoolean(key, default)

    fun getCoordinate(floatKey: String, stringKey: String, default: Float): Double {
        val target = if (isProfileKey(floatKey) || isProfileKey(stringKey)) activeProfilePrefs else globalPrefs
        val source = if (target.contains(stringKey) || target.contains(floatKey)) target else globalPrefs
        return source.getSafeCoordinate(floatKey, stringKey, default)
    }

    fun getInt(key: String, default: Int): Int = readPrefs(key).getInt(key, default)

    fun getLong(key: String, default: Long): Long = readPrefs(key).getLong(key, default)

    fun putString(key: String, value: String) {
        putString(key, value, profileId = null)
    }

    internal fun putString(key: String, value: String?, profileId: String?) {
        prefsForKey(key, profileId).edit { putString(key, value) }
    }

    /** Persiste una marca cuyo valor debe sobrevivir a la muerte inmediata del proceso. */
    @WorkerThread
    fun putStringSync(key: String, value: String, profileId: String? = null): Boolean =
        prefsForKey(key, profileId).edit().putString(key, value).commit()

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
            activeProfilePrefs.edit { putCoordinate(floatKey, stringKey, value) }
        } else {
            globalPrefs.edit { putCoordinate(floatKey, stringKey, value) }
        }
    }

    // FIX: remove() elimina clave real en lugar de escribir string vacío.
    // Bug anterior: putString(key, "") dejaba contains(key)==true → fallback a globalPrefs nunca ejecutaba.
    fun remove(key: String) {
        prefsForKey(key).edit { remove(key) }
    }

    @WorkerThread
    fun clearAllSettings(): Boolean {
        val stores = PROFILES.map {
            appContext.getSharedPreferences(profilePrefsFile(it), Context.MODE_PRIVATE)
        } + globalPrefs
        val imageKeys = listOf(Prefs.Key.FOTO_PAPA, Prefs.Key.FOTO_RUBEN,
            Prefs.Key.WALLPAPER_PATH, Prefs.Key.WALLPAPER_PREPARED_PATH)
        for (store in stores) {
            if (!store.edit().clear().commit()) return false
        }
        val retained = stores.flatMap { store -> imageKeys.mapNotNull {
            store.getSafeString(it, "").takeIf(String::isNotBlank)
        } }.toSet()
        // A previous partial reset may already have forgotten the paths of its images.
        appContext.filesDir.listFiles().orEmpty().filterNot { it.absolutePath in retained }.forEach { candidate ->
            try {
                val file = candidate.absoluteFile
                val directory = appContext.filesDir.canonicalFile
                if (file.parentFile?.canonicalFile == directory &&
                    file.canonicalFile == File(directory, file.name) &&
                    ownedImageName.matches(file.name) && file.isFile && !file.delete()) {
                    android.util.Log.w("ProfilePrefs", "No se pudo eliminar la imagen: ${file.name}")
                }
            } catch (error: IOException) {
                android.util.Log.w("ProfilePrefs", "No se pudo limpiar una imagen del perfil", error)
            }
        }
        return true
    }

    private fun profilePreferences(profileId: String): SharedPreferences =
        appContext.getSharedPreferences(profilePrefsFile(normalizeProfile(profileId)), Context.MODE_PRIVATE)

    private fun prefsForKey(key: String, profileId: String? = null): SharedPreferences =
        if (isProfileKey(key)) profilePreferences(profileId ?: activeProfile) else globalPrefs

    private fun readPrefs(key: String, profileId: String? = null): SharedPreferences {
        val target = prefsForKey(key, profileId)
        return if (target === globalPrefs || target.contains(key)) target else globalPrefs
    }

    @WorkerThread
    internal fun replaceProfileStringsSync(profileId: String, values: Map<String, String?>): Map<String, String?>? =
        appContext.getSharedPreferences(profilePrefsFile(normalizeProfile(profileId)), Context.MODE_PRIVATE)
            .replaceStringsSync(values)

    companion object {
        private val lock = Any()
        private val ownedImageName = Regex(
            "(foto_(papa|ruben)_perfil|((papa|ruben)_)?wallpaper_custom)(_[0-9a-f-]+)?(_fb)?\\.jpg"
        )
        const val PROFILE_PAPA  = "PAPA"
        const val PROFILE_RUBEN = "RUBEN"
        const val PROFILE_NONE  = "NONE"

        // FIX 2: array mutable → List inmutable. Antes: PROFILES[0] = "X" era posible.
        val PROFILES: List<String> = listOf(PROFILE_PAPA, PROFILE_RUBEN)

        fun normalizeDefaultProfile(profileId: String?): String = when (profileId) {
            PROFILE_PAPA -> PROFILE_PAPA
            PROFILE_RUBEN -> PROFILE_RUBEN
            else -> PROFILE_NONE
        }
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
