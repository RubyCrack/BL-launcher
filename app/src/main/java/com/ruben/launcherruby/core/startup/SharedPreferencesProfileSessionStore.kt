package com.ruben.launcherruby.core.startup

import android.content.SharedPreferences
import androidx.core.content.edit
import com.ruben.launcherruby.core.prefs.Prefs

internal class SharedPreferencesProfileSessionStore(
    private val preferences: SharedPreferences
) : ProfileSessionStore {
    override val activeProfile: String?
        get() = preferences.getString(Prefs.Key.SESION_ACTIVA, null)

    override val confirmed: Boolean
        get() = preferences.getBoolean(Prefs.Key.SESION_CONFIRMADA, false)

    override val bootId: String?
        get() = preferences.getString(Prefs.Key.SESION_BOOT_ID, null)

    override fun clear() {
        preferences.edit {
            remove(Prefs.Key.SESION_ACTIVA)
            remove(Prefs.Key.SESION_CONFIRMADA)
            remove(Prefs.Key.SESION_BOOT_ID)
        }
    }

    override fun consumeConfirmation() {
        preferences.edit { remove(Prefs.Key.SESION_CONFIRMADA) }
    }

    override fun save(activeProfile: String, bootId: String?) {
        preferences.edit {
            putString(Prefs.Key.SESION_ACTIVA, activeProfile)
            putBoolean(Prefs.Key.SESION_CONFIRMADA, true)
            putString(Prefs.Key.SESION_BOOT_ID, bootId)
        }
    }
}
