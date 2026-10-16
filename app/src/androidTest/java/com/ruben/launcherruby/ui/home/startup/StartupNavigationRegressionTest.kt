package com.ruben.launcherruby.ui.home.startup

import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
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
import kotlinx.coroutines.cancel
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

    @Test fun secondAppMustNotLaunchOverAnUnrelatedForegroundApp() {
        val starts = AtomicInteger()
        val prefix = "startup-audit-${UUID.randomUUID()}-"
        val stores = CopyOnWriteArrayList<SharedPreferences>()
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun startActivity(intent: Intent) { starts.incrementAndGet() }
            override fun getSharedPreferences(name: String, mode: Int) =
                target.getSharedPreferences(prefix + name, mode).also { stores += it }
        }
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        lateinit var controller: HomeAutoLaunchController
        main {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            controller = HomeAutoLaunchController(context, ProfilePrefsManager(context), owner.lifecycleScope,
                isActivityUnavailable = { false }, isPackagePlaybackActive = { false },
                isLauncherForeground = { false }, isUserBusyInSettings = { false })
        }
        try {
            main {
                val method = HomeAutoLaunchController::class.java.getDeclaredMethod("executeAutoLaunch",
                    String::class.java, String::class.java, String::class.java, kotlin.jvm.functions.Function0::class.java)
                    .apply { isAccessible = true }
                method.invoke(controller, null, target.packageName, "never", {})
                val pending = HomeAutoLaunchController::class.java.getDeclaredField("pendingSecondLaunchRunnable")
                    .apply { isAccessible = true }.get(controller) as Runnable
                pending.run()
            }
            instrumentation.waitForIdleSync()
            assertEquals("Second launch ignored the foreground ownership guard", 0, starts.get())
        } finally {
            main { controller.destroy(); owner.lifecycleScope.cancel() }
            stores.distinct().forEach { it.edit().clear().commit() }
        }
    }
    @Test fun secondAppContinuesAfterEitherImmediateOrFallbackFirstLaunch() {
        for (backgroundAccepted in listOf(false, true)) {
            val starts = AtomicInteger()
            val checks = AtomicInteger()
            val prefix = "startup-audit-${UUID.randomUUID()}-"
            val stores = CopyOnWriteArrayList<SharedPreferences>()
            var homeForeground = true
            val context = object : ContextWrapper(target) {
                override fun getApplicationContext(): Context = this
                override fun startActivity(intent: Intent) { starts.incrementAndGet(); homeForeground = false }
                override fun getSharedPreferences(name: String, mode: Int) =
                    target.getSharedPreferences(prefix + name, mode).also { stores += it }
            }
            val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
            lateinit var controller: HomeAutoLaunchController
            try {
                main {
                    owner.lifecycle.currentState = Lifecycle.State.RESUMED
                    controller = HomeAutoLaunchController(context, ProfilePrefsManager(context), owner.lifecycleScope,
                        isActivityUnavailable = { false }, isPackagePlaybackActive = { false },
                        tryResumeInBackground = { it == target.packageName && backgroundAccepted },
                        isLauncherForeground = { homeForeground }, stillInFirstApp = { pkg, since ->
                            assertEquals(target.packageName, pkg)
                            assertTrue(since > 0)
                            checks.incrementAndGet()
                            true
                        })
                    val method = HomeAutoLaunchController::class.java.getDeclaredMethod("executeAutoLaunch",
                        String::class.java, String::class.java, String::class.java, kotlin.jvm.functions.Function0::class.java)
                        .apply { isAccessible = true }
                    method.invoke(controller, target.packageName, "com.android.settings", "never", {})
                    if (backgroundAccepted) {
                        @Suppress("UNCHECKED_CAST")
                        val pending = HomeAutoLaunchController::class.java.getDeclaredField("pendingBackgroundResumeChecks")
                            .apply { isAccessible = true }.get(controller) as Set<Runnable>
                        pending.single().run()
                    }
                    assertEquals(1, starts.get())
                    val pending = HomeAutoLaunchController::class.java.getDeclaredField("pendingSecondLaunchRunnable")
                        .apply { isAccessible = true }.get(controller) as Runnable
                    pending.run()
                }
                val deadline = System.nanoTime() + 3_000_000_000L
                while (starts.get() < 2 && System.nanoTime() < deadline) Thread.sleep(10)
                assertEquals(2, starts.get())
                assertEquals(1, checks.get())
            } finally {
                main { controller.destroy(); owner.lifecycleScope.cancel() }
                stores.distinct().forEach { it.edit().clear().commit() }
            }
        }
    }

}
