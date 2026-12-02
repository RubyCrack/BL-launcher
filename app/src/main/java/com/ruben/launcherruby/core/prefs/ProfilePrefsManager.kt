package com.ruben.launcherruby.core.prefs

import com.ruben.launcherruby.core.prefs.getSafeCoordinate
import com.ruben.launcherruby.core.prefs.getSafeString
import com.ruben.launcherruby.core.prefs.putCoordinate
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ProfilePrefsManager(context: Context) {

    private val appContext = context.applicationContext
    private val globalPrefs: SharedPreferences =
        appContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
    private val activeProfilePrefs: SharedPreferences
        get() = profilePreferences(activeProfile)

    val activeProfile: String
        get() = normalizeProfile(globalPrefs.getSafeNullableString(Prefs.Key.PERFIL_ACTIVO))

    @WorkerThread
    fun setActiveProfile(profileId: String): Boolean {
        val normalized = normalizeProfile(profileId)
        return runBlocking { lock.withLock {
            if (globalPrefs.replaceStringsSync(mapOf(Prefs.Key.PERFIL_ACTIVO to normalized)) == null) {
                return@withLock false
            }
            com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics.invalidateStaticCache()
            true
        } }
    }

    /** A null selection clears the session while retaining the last active profile. */
    @WorkerThread
    fun setActiveProfileAndSession(profileId: String?, bootId: String?): Boolean = runBlocking { lock.withLock {
        val previousProfile = globalPrefs.getSafeNullableString(Prefs.Key.PERFIL_ACTIVO)
        val previousSession = globalPrefs.getSafeNullableString(Prefs.Key.SESION_ACTIVA)
        val previousConfirmation = if (globalPrefs.contains(Prefs.Key.SESION_CONFIRMADA))
            globalPrefs.getSafeBoolean(Prefs.Key.SESION_CONFIRMADA, false) else null
        val previousBoot = globalPrefs.getSafeNullableString(Prefs.Key.SESION_BOOT_ID)
        fun write(active: String?, session: String?, confirmed: Boolean?, boot: String?): Boolean =
            globalPrefs.edit().apply {
                putString(Prefs.Key.PERFIL_ACTIVO, active)
                putString(Prefs.Key.SESION_ACTIVA, session)
                if (confirmed == null) remove(Prefs.Key.SESION_CONFIRMADA)
                else putBoolean(Prefs.Key.SESION_CONFIRMADA, confirmed)
                putString(Prefs.Key.SESION_BOOT_ID, boot)
            }.commit()
        val selected = profileId?.takeUnless { it.equals(PROFILE_NONE, ignoreCase = true) }?.let(::normalizeProfile)
        if (!write(selected ?: previousProfile, selected, selected?.let { true }, bootId.takeIf { selected != null })) {
            // A failed commit can still update memory; restore the complete selection together.
            write(previousProfile, previousSession, previousConfirmation, previousBoot)
            return@withLock false
        }
        com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics.invalidateStaticCache()
        true
    } }

    fun getString(key: String, default: String): String = readPrefs(key).getSafeString(key, default)

    fun getNullableString(key: String): String? = getNullableString(key, profileId = null)

    internal fun getNullableString(key: String, profileId: String?): String? {
        val source = readPrefs(key, profileId)
        return source.getSafeNullableString(key)?.takeIf { it.isNotEmpty() }
    }

    fun getBoolean(key: String, default: Boolean): Boolean = readPrefs(key).getSafeBoolean(key, default)

    fun getCoordinate(floatKey: String, stringKey: String, default: Float): Double =
        getCoordinate(floatKey, stringKey, default, profileId = null)

    private fun getCoordinate(floatKey: String, stringKey: String, default: Float, profileId: String?): Double {
        val target = if (isProfileKey(floatKey) || isProfileKey(stringKey)) {
            profilePreferences(profileId ?: activeProfile)
        } else {
            globalPrefs
        }
        val source = if (target.contains(stringKey) || target.contains(floatKey)) target else globalPrefs
        return source.getSafeCoordinate(floatKey, stringKey, default)
    }

    internal fun getCoordinates(profileId: String? = null): Pair<Double, Double> {
        val resolved = profileId ?: activeProfile
        return getCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, Prefs.Default.LAT_DEFAULT, resolved) to
            getCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, Prefs.Default.LON_DEFAULT, resolved)
    }

    fun getInt(key: String, default: Int): Int = readPrefs(key).getSafeInt(key, default)

    fun getLong(key: String, default: Long): Long = readPrefs(key).getSafeLong(key, default)

    fun putString(key: String, value: String) {
        putString(key, value, profileId = null)
    }

    internal fun putString(key: String, value: String?, profileId: String?) {
        if (OwnedImages.isImageKey(key)) {
            OwnedImages.synchronized { prefsForKey(key, profileId).edit { putString(key, value) } }
        } else prefsForKey(key, profileId).edit { putString(key, value) }
    }

    /** Persiste una marca cuyo valor debe sobrevivir a la muerte inmediata del proceso. */
    @WorkerThread
    fun putStringSync(key: String, value: String, profileId: String? = null): Boolean =
        if (OwnedImages.isImageKey(key)) {
            OwnedImages.synchronized { prefsForKey(key, profileId).edit().putString(key, value).commit() }
        } else prefsForKey(key, profileId).edit().putString(key, value).commit()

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

    fun putCoordinates(lat: Double, lon: Double) {
        if (!lat.isFinite() || !lon.isFinite()) return
        val latProfiled = isProfileKey(Prefs.Key.LAT_DEFAULT) || isProfileKey(Prefs.Key.LAT_DEFAULT_STR)
        val lonProfiled = isProfileKey(Prefs.Key.LON_DEFAULT) || isProfileKey(Prefs.Key.LON_DEFAULT_STR)
        if (latProfiled == lonProfiled) {
            val target = if (latProfiled) activeProfilePrefs else globalPrefs
            target.edit {
                putCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, lat)
                putCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, lon)
            }
        } else {
            putCoordinate(Prefs.Key.LAT_DEFAULT, Prefs.Key.LAT_DEFAULT_STR, lat)
            putCoordinate(Prefs.Key.LON_DEFAULT, Prefs.Key.LON_DEFAULT_STR, lon)
        }
    }

    // FIX: remove() elimina clave real en lugar de escribir string vacío.
    // Bug anterior: putString(key, "") dejaba contains(key)==true → fallback a globalPrefs nunca ejecutaba.
    fun remove(key: String) {
        if (OwnedImages.isImageKey(key)) {
            OwnedImages.synchronized { prefsForKey(key).edit { remove(key) } }
        } else prefsForKey(key).edit { remove(key) }
    }

    @WorkerThread
    fun clearAllSettings(): Boolean {
        val cleared = runBlocking { lock.withLock {
            // Invalidate in-flight work even when a later store cannot be cleared.
            resetGenerationCounter.incrementAndGet()
            OwnedImages.synchronized {
                OwnedImages.invalidateImports()
                val stores = PROFILES.map {
                    appContext.getSharedPreferences(profilePrefsFile(it), Context.MODE_PRIVATE)
                } + globalPrefs
                // shortcut: no rollback commits on partial clear, ProfilePersistenceRegressionTest asserts exact commit count and retries clearAllSettings().
                for (store in stores) {
                    if (!store.edit().clear().commit()) return@synchronized false
                }
                true
            }
        } }
        if (!cleared) return false
        OwnedImages.synchronized {
            val toDelete = OwnedImages.collectUnreferencedLocked(
                appContext,
                appContext.filesDir.listFiles().orEmpty().toList(),
                includeTemps = true
            )
            OwnedImages.deleteFiles(toDelete)
        }
        com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics.invalidateStaticCache()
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
    internal fun replaceProfileStringsSync(profileId: String, values: Map<String, String?>): Map<String, String?>? {
        require(values.keys.all(::isProfileKey))
        return OwnedImages.synchronized {
            appContext.getSharedPreferences(profilePrefsFile(normalizeProfile(profileId)), Context.MODE_PRIVATE)
                .replaceStringsSync(values)
        }
    }

    companion object {
        private val lock = Mutex()
        private val resetGenerationCounter = java.util.concurrent.atomic.AtomicLong(0L)
        internal fun resetGeneration(): Long = resetGenerationCounter.get()
        internal suspend fun runIfResetGenerationCurrent(generation: Long, action: suspend () -> Unit): Boolean =
            lock.withLock {
                if (resetGenerationCounter.get() != generation) return false
                action()
                true
            }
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
