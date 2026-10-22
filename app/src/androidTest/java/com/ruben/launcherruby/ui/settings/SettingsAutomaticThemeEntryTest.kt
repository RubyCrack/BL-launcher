package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.activities.SettingsActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsAutomaticThemeEntryTest {
    @Test fun directFunctionsEntrySynchronizesAutoBeforeRendering() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val profile = context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
        val globalBefore = global.all.toMap()
        val profileBefore = profile.all.toMap()
        try {
            global.edit().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA").commit()
            val configured = ProfilePrefsManager(context)
            configured.putString(Prefs.Key.UI_THEME, "Light")
            configured.putString(Prefs.Key.MODO_OSCURO, "auto")
            configured.putInt(Prefs.Key.NOCHE_HORA_INI, 0)
            configured.putInt(Prefs.Key.NOCHE_HORA_FIN, 0)
            val intent = Intent(context, SettingsActivity::class.java)
                .putExtra("settings_section", "functions").putExtra("settings_tab", "location")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<SettingsActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    assertNotNull(activity.findViewById<android.view.View>(R.id.btnObtenerActuales))
                    assertEquals("Auto must work without opening Appearance", "Dark",
                        ProfilePrefsManager(activity).getString(Prefs.Key.UI_THEME, ""))
                }
            }
        } finally {
            try { restore(profile, profileBefore) } finally { restore(global, globalBefore) }
        }
    }

    private fun restore(prefs: SharedPreferences, values: Map<String, *>) {
        val edit = prefs.edit().clear()
        values.forEach { (key, value) -> when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> { @Suppress("UNCHECKED_CAST") edit.putStringSet(key, value as Set<String>) }
            else -> error("Unsupported preference type for $key")
        } }
        assertTrue(edit.commit())
    }
}
