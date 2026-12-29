package com.ruben.launcherruby.core.startup

import android.content.SharedPreferences
import androidx.core.content.edit
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.getSafeBoolean
import com.ruben.launcherruby.core.prefs.getSafeNullableString

internal class SharedPreferencesProfileSessionStore(
    private val preferences: SharedPreferences
) : ProfileSessionStore {
    override val activeProfile: String?
        get() = preferences.getSafeNullableString(Prefs.Key.SESION_ACTIVA)

    override val confirmed: Boolean
        get() = preferences.getSafeBoolean(Prefs.Key.SESION_CONFIRMADA, false)

    override val bootId: String?
        get() = preferences.getSafeNullableString(Prefs.Key.SESION_BOOT_ID)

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

}
