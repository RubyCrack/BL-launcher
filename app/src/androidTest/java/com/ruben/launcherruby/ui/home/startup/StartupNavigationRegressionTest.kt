package com.ruben.launcherruby.ui.home.startup

import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.startup.ProfileSessionCoordinator
import com.ruben.launcherruby.core.startup.SharedPreferencesProfileSessionStore
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.main.profile.MainProfileLaunchController
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class StartupNavigationRegressionTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val target get() = instrumentation.targetContext
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun pausedSelectorMustNotOpenHomeAfterAnOldProfileWriteFinishes() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val navigated = CountDownLatch(1)
        val blockOnce = AtomicBoolean(true)
        val prefix = "startup-audit-${UUID.randomUUID()}-"
        val stores = CopyOnWriteArrayList<SharedPreferences>()
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val actual = target.getSharedPreferences(prefix + name, mode).also { stores += it }
                return object : SharedPreferences by actual {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = actual.edit()
                        var setsProfile = false
                        return object : SharedPreferences.Editor by editor {
                            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                                if (key == Prefs.Key.PERFIL_ACTIVO) setsProfile = true
                                editor.putString(key, value)
                                return this
                            }
                            override fun commit(): Boolean {
                                if (setsProfile && blockOnce.compareAndSet(true, false)) {
                                    entered.countDown()
                                    check(release.await(5, TimeUnit.SECONDS))
                                }
                                return editor.commit()
                            }
                        }
                    }
                }
            }
        }
        val attempted = CopyOnWriteArrayList<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.component?.className != HomeActivity::class.java.name) return null
                attempted += intent
                navigated.countDown()
                return Instrumentation.ActivityResult(0, null)
            }
        }
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            instrumentation.addMonitor(monitor)
            try {
                scenario.onActivity { activity ->
                    val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
                    val controller = MainProfileLaunchController(activity, prefs, ProfilePrefsManager(context),
                        ProfileSessionCoordinator(SharedPreferencesProfileSessionStore(prefs)))
                    assertTrue(controller.launchProfile("PAPA", activateSession = true))
                }
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                scenario.moveToState(Lifecycle.State.CREATED)
                release.countDown()
                navigated.await(2, TimeUnit.SECONDS)
                assertEquals("A stopped selector still attempted to open Home", 0, attempted.size)
            } finally {
                release.countDown()
                instrumentation.removeMonitor(monitor)
                stores.distinct().forEach { it.edit().clear().commit() }
            }
        }
    }

    @Test fun secondAppMustNotLaunchOverAnUnrelatedForegroundApp() = kotlinx.coroutines.runBlocking {
        val starts = AtomicInteger()
        val sequence = StartupAppSequence(
            canRun = { true }, isHomeForeground = { false }, stillInApp = { false },
            isAlreadyPlaying = { false }, tryResumeInBackground = { false }, isPlaybackActive = { false },
            openPackage = { starts.incrementAndGet(); true }
        )
        sequence.run(listOf(target.packageName)) {}
        assertEquals("Launch ignored the foreground ownership guard", 0, starts.get())
    }

    @Test fun secondAppContinuesAfterEitherImmediateOrFallbackFirstLaunch() = kotlinx.coroutines.runBlocking {
        for (backgroundAccepted in listOf(false, true)) {
            var starts = 0
            var checks = 0
            var homeForeground = true
            var clock = 1L
            val sequence = StartupAppSequence(
                canRun = { true }, isHomeForeground = { homeForeground },
                stillInApp = { opened ->
                    assertEquals(target.packageName, opened.packageName)
                    assertTrue(opened.openedAtMs > 0)
                    checks++
                    true
                },
                isAlreadyPlaying = { false },
                tryResumeInBackground = { it == target.packageName && backgroundAccepted },
                isPlaybackActive = { false },
                openPackage = { starts++; homeForeground = false; true },
                nowMs = { clock }, epochMs = { clock }, wait = { clock += it }
            )
            sequence.run(listOf(target.packageName, "com.android.settings")) {}
            assertEquals(2, starts)
            assertEquals(1, checks)
        }
    }
}
