package com.ruben.launcherruby.core.diagnostics.recording

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class HomeDiagnosticContextTest {
    @Test fun realHomePublishesInflatedDashboardAndRecreationOwnsNewToken() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val global = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val profileStore = app.getSharedPreferences("${Prefs.FILE}_profile_ruben", Context.MODE_PRIVATE)
        val oldGlobal = global.all.toMap()
        val oldProfile = profileStore.all.toMap()
        val homes = CopyOnWriteArrayList<HomeActivity>()
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) { if (activity is HomeActivity) homes.add(activity) }
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        }
        app.registerActivityLifecycleCallbacks(callbacks)
        try {
            global.edit().putString(Prefs.Key.PERFIL_ACTIVO, "RUBEN")
                .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
                .putBoolean("startup_permissions_prompted_v1", true)
                .putBoolean("startup_follow_up_allowed_v1", false).commit()
            val prefs = ProfilePrefsManager(app)
            prefs.putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false)
            prefs.putStringSync(Prefs.Key.DASHBOARD_TIPO, "card")
            prefs.putStringSync(Prefs.Key.GRAPHICS_QUALITY, "enhanced")
            val previousToken = DiagnosticGraphicsContext.home.current.token
            val home = instrumentation.startActivitySync(Intent(app, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as HomeActivity
            assertTrue("Inflated Home must register its own diagnostic token",
                DiagnosticGraphicsContext.home.current.token > previousToken)
            await { DiagnosticGraphicsContext.home.current.applied["dashboard"] == "card" }
            val first = DiagnosticGraphicsContext.home.current
            assertEquals("card", first.dashboard)
            assertEquals("enhanced", first.applied["quality"])
            assertTrue(DiagnosticGraphicsContext.capture(app).runtime.contains("homeDashboard=card"))
            prefs.putStringSync(Prefs.Key.DASHBOARD_TIPO, "classic")
            instrumentation.runOnMainSync { home.recreate() }
            await { DiagnosticGraphicsContext.home.current.token > first.token &&
                DiagnosticGraphicsContext.home.current.applied["dashboard"] == "classic" }
            val current = DiagnosticGraphicsContext.home.current
            assertEquals("classic", current.dashboard)
            // Late old-Home publications must not replace the recreated Activity's context.
            DiagnosticGraphicsContext.home.apply(first.token, mapOf("dashboard" to "card"))
            DiagnosticGraphicsContext.home.setForeground(first.token, false)
            assertEquals(current, DiagnosticGraphicsContext.home.current)
        } finally {
            instrumentation.runOnMainSync { homes.forEach { if (!it.isDestroyed) it.finish() } }
            instrumentation.waitForIdleSync()
            app.unregisterActivityLifecycleCallbacks(callbacks)
            restore(global, oldGlobal)
            restore(profileStore, oldProfile)
        }
    }

    private fun restore(prefs: SharedPreferences, values: Map<String, *>) {
        val edit = prefs.edit().clear()
        for ((key, value) in values) when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
        edit.commit()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue("Timed out waiting for real Home context", condition())
    }
}
